# OpenTelemetry Assignment Answers

## Practical implementation

The existing Spring Boot CRUD behavior is preserved. `UserService` now uses the OpenTelemetry API, which is supplied with its SDK by the Java Agent at runtime. The Java Agent creates the HTTP server spans; the application does not create its own HTTP spans. The starter uses an H2 in-memory database, and no manual database spans are added.

### Tracing

`createUser` and `deleteUser` create business spans named `create-user` and `delete-user`. Each span is made current while its service operation runs, so it is a child of the automatically instrumented HTTP span. The spans carry `operation.name` and `user.id` when the ID is known. A thrown runtime exception is recorded on the manual span, changes its status to `ERROR`, and adds `error.type` for clear console output.

The `getUser` operation deliberately creates no manual span. With the Java Agent active, a GET request is represented by its automatic HTTP span.

The service's common instrumentation path follows this pattern:

```java
Span span = manualSpan
        ? tracer.spanBuilder(manualSpanName).startSpan()
        : Span.current();
if (manualSpan) {
    span.setAttribute("operation.name", manualSpanName);
    if (userId != null) {
        span.setAttribute("user.id", userId);
    }
}

try (Scope ignored = manualSpan ? span.makeCurrent() : null) {
    logOperation("started", operation, userId, null);
    try {
        T result = action.get();
        recordMetrics(operation, "success", startNanos);
        logOperation("succeeded", operation, userId, null);
        return result;
    } catch (RuntimeException exception) {
        recordMetrics(operation, "error", startNanos);
        if (manualSpan) {
            span.recordException(exception);
            span.setStatus(StatusCode.ERROR, exception.getClass().getSimpleName());
        }
        logOperation("failed", operation, userId, exception.getClass().getSimpleName());
        throw exception;
    }
} finally {
    if (manualSpan) {
        span.end();
    }
}
```

### Metrics

The service registers the counter `users.operation.count` and histogram `users.operation.duration` (seconds). Both use only the bounded attributes `operation` (`create`, `get`, `delete`) and `status` (`success`, `error`). The user ID is not a metric attribute, avoiding an unbounded series for individual users.

### Logging

Each operation logs when it starts, succeeds, or fails. Log fields include the operation and outcome, the user ID where one is available, and the active `trace_id` and `span_id`. Failure logs contain the exception type rather than the exception message; request email addresses and other payload data are not logged.

### Running the application

Build and run:

```bash
mvn clean test package
```

Download the OpenTelemetry Java Agent and use its console exporters to view telemetry right in the terminal; no observability UI is needed for this local mode:

```bash
curl -L -o opentelemetry-javaagent.jar \
  https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/download/v2.34.0/opentelemetry-javaagent.jar
export OTEL_SERVICE_NAME=crud-otel-application
export OTEL_TRACES_EXPORTER=console
export OTEL_METRICS_EXPORTER=console
export OTEL_LOGS_EXPORTER=none
export OTEL_METRIC_EXPORT_INTERVAL=10000
java -javaagent:./opentelemetry-javaagent.jar \
  -jar target/observability-skeleton-0.0.1-SNAPSHOT.jar
```

The agent prints spans as each request completes and prints metric snapshots every 10 seconds. To export to the instructor's observability environment instead, set `OTEL_TRACES_EXPORTER=otlp`, `OTEL_METRICS_EXPORTER=otlp`, and configure `OTEL_EXPORTER_OTLP_ENDPOINT` and the matching protocol. Do not commit credentials.

Generate successful and failed operations:

```bash
curl -i -X POST http://localhost:8080/users \
  -H 'Content-Type: application/json' \
  -d '{"name":"Telemetry Demo","email":"otel-demo@example.com"}'
curl -i http://localhost:8080/users/1
curl -i http://localhost:8080/users/999
curl -i -X DELETE http://localhost:8080/users/1
curl -i -X DELETE http://localhost:8080/users/999
```

The application seeds user `1` at startup. The supplied observability environment is used to view traces and exported metrics; logs are emitted to the application's standard output and include correlation IDs.

## Troubleshooting exercise

**Example failure:** `DELETE /users/999`.

1. **Which operation failed?** The delete operation failed for user ID `999`.
2. **Where did it fail?** `UserService.deleteUser` could not find the user in `UserRepository`; it raised `UserNotFoundException`. The API returns `404`.
3. **How is the error represented in the trace?** The Java Agent's HTTP DELETE server span captures the request. Its `delete-user` child span has `ERROR` status, a recorded exception event, and `error.type=UserNotFoundException`.
4. **Which log belongs to the trace?** The service emits a failed-operation log with `operation=delete`, `user.id=999`, `error.type=UserNotFoundException`, and the active trace and span IDs. Those IDs identify the request trace and child operation span.
5. **How is the failure reflected in metrics?** The counter records one operation with `operation=delete` and `status=error`; the duration histogram records the elapsed time for that failed delete. Neither metric uses the user ID as a label.

## Best-practices review

### Original snippet with violations

```java
// Inside a Spring Boot service
public void updateProfile(User user) {
    Span span = tracer.spanBuilder("update-profile").startSpan();
    // Violation: the span is never ended, so it remains incomplete and is not exported as finished.
    // Violation: it is not made current in a try-with-resources Scope, so nested work cannot
    // reliably inherit this span as its parent.
    span.setAttribute("user.password", user.getPassword());
    // Violation: passwords are secrets and must never be copied into telemetry.
    database.save(user);
    // Violation: failures are neither recorded on the span nor marked with ERROR status.
}
```

At least three practices are missed: span lifecycle management, context propagation, and safe telemetry. The snippet also lacks failure recording and error status. A safer pattern is to make the span current in a scope, record the exception and set error status when work fails, and always end the span in a `finally` block. Use a non-sensitive identifier such as `user.id` when appropriate; do not capture passwords.

## Knowledge check

1. **A — Logs, Metrics, Traces.** These are the three primary telemetry signals used to understand events, aggregate behavior, and request flow.
2. **B — OpenTracing and OpenCensus.** Their efforts converged into the vendor-neutral OpenTelemetry project.
3. **C — The API defines interfaces; the SDK implements them and manages lifecycle.** Applications can instrument through the API while the SDK configures processing and exporters.
4. **C — Collect telemetry without modifying application source code.** The Java Agent instruments supported libraries and frameworks at runtime.
5. **B — Standardize naming rules for attributes, span names, and metrics.** Semantic conventions make telemetry easier to interpret consistently across services and tools.
6. **B — `traceparent`.** It is the W3C Trace Context header used to propagate trace identity and parent information.
7. **B — A vendor-neutral centralized telemetry pipeline.** The Collector can receive, process, and export telemetry without coupling each service directly to a backend.
8. **A — Head sampling decides at the start; tail sampling decides after the trace completes.** Tail sampling can use the completed trace's outcome, but needs to retain trace data while deciding.
9. **B — User-defined key-value pairs propagated across services.** Baggage carries contextual values; it should not be used for secrets or high-volume data.
10. **C — OTLP.** OpenTelemetry Protocol is the native protocol for exporting telemetry to compatible collectors and backends.
