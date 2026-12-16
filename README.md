# OpenTelemetry CRUD Application

This Spring Boot application exposes a small user CRUD API and instruments its service operations with OpenTelemetry. The Java Agent creates the HTTP server spans; the application adds business spans for create and delete, low-cardinality metrics for all three operations, and context-enriched logs.

## Requirements

- Java 17 or newer
- Maven 3.8+
- Access to an OpenTelemetry OTLP endpoint (use the endpoint and credentials provided by your instructor)

## Build and run without the Java Agent

```bash
mvn clean test package
mvn spring-boot:run
```

The API listens on `http://localhost:8080`. Running without the agent still supports the existing CRUD behavior and console logs; telemetry APIs safely use their no-op implementation.

## Run with the OpenTelemetry Java Agent

Download the Java Agent from the official OpenTelemetry releases page. For example:

```bash
curl -L -o opentelemetry-javaagent.jar \
  https://github.com/open-telemetry/opentelemetry-java-instrumentation/releases/download/v2.34.0/opentelemetry-javaagent.jar
mvn clean package
```

### Run locally and print telemetry in the terminal

The Java Agent includes console exporters, so local traces and metrics can be inspected without a separate dashboard or collector:

```bash
export OTEL_SERVICE_NAME=crud-otel-application
export OTEL_TRACES_EXPORTER=console
export OTEL_METRICS_EXPORTER=console
export OTEL_LOGS_EXPORTER=none
export OTEL_METRIC_EXPORT_INTERVAL=10000
java -javaagent:./opentelemetry-javaagent.jar \
  -jar target/observability-skeleton-0.0.1-SNAPSHOT.jar
```

The agent prints completed spans and periodic metric snapshots to standard output. Application logs are also written there.

### Export to an OTLP observability environment

To send telemetry to an instructor-provided Collector or backend instead, use its endpoint and protocol:

```bash
export OTEL_SERVICE_NAME=crud-otel-application
export OTEL_EXPORTER_OTLP_ENDPOINT=http://localhost:4317
export OTEL_EXPORTER_OTLP_PROTOCOL=grpc
export OTEL_TRACES_EXPORTER=otlp
export OTEL_METRICS_EXPORTER=otlp
export OTEL_LOGS_EXPORTER=none
java -javaagent:./opentelemetry-javaagent.jar \
  -jar target/observability-skeleton-0.0.1-SNAPSHOT.jar
```

Replace the example endpoint with the address supplied for your environment. For OTLP/HTTP use the HTTP endpoint and set `OTEL_EXPORTER_OTLP_PROTOCOL=http/protobuf`. Add any required authentication headers as directed; do not commit credentials.

The agent instruments Spring MVC HTTP requests and propagates trace context. It creates the server span; `UserService` creates the `create-user` and `delete-user` child spans. The GET operation has no manual span. The starter uses an H2 in-memory database; no manual database spans are added.

## API and example traffic

| Method | Endpoint | Result |
|---|---|---|
| `POST` | `/users` | Creates a user; returns `201` |
| `GET` | `/users/{id}` | Returns a user or `404` |
| `DELETE` | `/users/{id}` | Deletes a user; returns `204` or `404` |

Use a unique email each time the create request is run:

```bash
curl -i -X POST http://localhost:8080/users \
  -H 'Content-Type: application/json' \
  -d '{"name":"Telemetry Demo","email":"otel-demo@example.com"}'
curl -i http://localhost:8080/users/1
curl -i http://localhost:8080/users/999
curl -i -X DELETE http://localhost:8080/users/1
curl -i -X DELETE http://localhost:8080/users/999
```

The application seeds three users on startup, including user `1`. A missing user returns `404`, which is useful for observing an error path.

## Telemetry produced

- **Traces:** Java Agent HTTP server spans. Create and delete requests have a manual service span (`create-user` or `delete-user`) beneath the HTTP span. Manual spans include `operation.name` and, when available, `user.id`; failures record the exception, set error status, and add `error.type`.
- **Metrics:** `users.operation.count` is a counter and `users.operation.duration` is a histogram in seconds. Both have only `operation` (`create`, `get`, or `delete`) and `status` (`success` or `error`) attributes. User IDs are deliberately not metric labels.
- **Logs:** The application writes operation-started, succeeded, and failed events to standard output. Entries include operation, outcome, and user ID where available, plus `trace_id` and `span_id` when an active span exists. Request payloads and email addresses are not logged.

In the instructor-provided observability environment, select the `crud-otel-application` service to inspect traces, metrics, and logs. Search for the metric names above; filter by operation and status to distinguish successful and failed calls. Follow a trace ID from a log line to the corresponding trace.

## Troubleshooting example

For `DELETE /users/999`, the repository lookup returns no user and `UserNotFoundException` is raised. The automatic HTTP span shows the request and its `404` result; its `delete-user` child span has error status and the recorded exception. The application emits a failed-operation log for `operation=delete` and `user.id=999`, with trace and span IDs. The metrics include one `delete/error` count and a duration observation for that request.

## Tests

```bash
mvn test
```

The tests cover the existing create, read, and delete behavior, including duplicate email and missing-user cases.
