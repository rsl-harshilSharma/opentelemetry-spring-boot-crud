package com.example.observability.service;

import com.example.observability.dto.UserRequest;
import com.example.observability.dto.UserResponse;
import com.example.observability.entity.User;
import com.example.observability.exception.DuplicateEmailException;
import com.example.observability.exception.UserNotFoundException;
import com.example.observability.repository.UserRepository;
import io.opentelemetry.api.GlobalOpenTelemetry;
import io.opentelemetry.api.OpenTelemetry;
import io.opentelemetry.api.common.AttributeKey;
import io.opentelemetry.api.common.Attributes;
import io.opentelemetry.api.metrics.DoubleHistogram;
import io.opentelemetry.api.metrics.LongCounter;
import io.opentelemetry.api.trace.Span;
import io.opentelemetry.api.trace.SpanContext;
import io.opentelemetry.api.trace.StatusCode;
import io.opentelemetry.api.trace.Tracer;
import io.opentelemetry.context.Scope;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.function.Supplier;

/**
 * Service layer that contains business logic for User operations.
 */
@Service
public class UserService {

    private static final Logger logger = LoggerFactory.getLogger(UserService.class);
    private static final AttributeKey<String> OPERATION_ATTRIBUTE = AttributeKey.stringKey("operation");
    private static final AttributeKey<String> STATUS_ATTRIBUTE = AttributeKey.stringKey("status");

    private final UserRepository userRepository;
    private final Tracer tracer;
    private final LongCounter operationCount;
    private final DoubleHistogram operationDuration;

    public UserService(UserRepository userRepository) {
        this.userRepository = userRepository;
        OpenTelemetry openTelemetry = GlobalOpenTelemetry.get();
        this.tracer = openTelemetry.getTracer(UserService.class.getName());
        var meter = openTelemetry.getMeter(UserService.class.getName());
        this.operationCount = meter.counterBuilder("users.operation.count")
                .setDescription("Number of user operations by operation and outcome")
                .setUnit("{operation}")
                .build();
        this.operationDuration = meter.histogramBuilder("users.operation.duration")
                .setDescription("Duration of user operations")
                .setUnit("s")
                .build();
    }

    /**
     * Create a new user.
     *
     * @param request request containing name and email
     * @return created user response
     */
    @Transactional
    public UserResponse createUser(UserRequest request) {
        return observe("create", "create-user", null, true, () -> {
            if (userRepository.existsByEmail(request.getEmail())) {
                throw new DuplicateEmailException("Email already exists: " + request.getEmail());
            }

            User user = new User();
            user.setName(request.getName());
            user.setEmail(request.getEmail());

            User saved = userRepository.save(user);
            Span.current().setAttribute("user.id", saved.getId());
            return toResponse(saved);
        });
    }

    /**
     * Retrieve a user by id.
     *
     * @param id user id
     * @return user response
     */
    @Transactional(readOnly = true)
    public UserResponse getUser(Long id) {
        return observe("get", null, id, false, () -> {
            User user = userRepository.findById(id)
                    .orElseThrow(() -> new UserNotFoundException("User not found with id: " + id));
            return toResponse(user);
        });
    }

    /**
     * Delete a user by id.
     *
     * @param id user id
     */
    @Transactional
    public void deleteUser(Long id) {
        observe("delete", "delete-user", id, true, () -> {
            User user = userRepository.findById(id)
                    .orElseThrow(() -> new UserNotFoundException("User not found with id: " + id));
            userRepository.delete(user);
            return null;
        });
    }

    private <T> T observe(String operation, String manualSpanName, Long userId,
                          boolean manualSpan, Supplier<T> action) {
        Span span = manualSpan
                ? tracer.spanBuilder(manualSpanName).startSpan()
                : Span.current();
        if (manualSpan) {
            span.setAttribute("operation.name", manualSpanName);
            if (userId != null) {
                span.setAttribute("user.id", userId);
            }
        }

        long startNanos = System.nanoTime();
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
                    span.setAttribute("operation.status", "error");
                    span.setAttribute("error.type", exception.getClass().getName());
                }
                logOperation("failed", operation, userId, exception.getClass().getSimpleName());
                throw exception;
            }
        } finally {
            if (manualSpan) {
                span.end();
            }
        }
    }

    private void recordMetrics(String operation, String status, long startNanos) {
        Attributes attributes = Attributes.of(
                OPERATION_ATTRIBUTE, operation,
                STATUS_ATTRIBUTE, status);
        operationCount.add(1, attributes);
        operationDuration.record((System.nanoTime() - startNanos) / 1_000_000_000.0, attributes);
    }

    private void logOperation(String event, String operation, Long userId, String errorType) {
        SpanContext context = Span.current().getSpanContext();
        String traceId = context.isValid() ? context.getTraceId() : "unavailable";
        String spanId = context.isValid() ? context.getSpanId() : "unavailable";
        if (errorType != null) {
            logger.error("User operation {} operation={} user.id={} error.type={} trace_id={} span_id={}",
                    event, operation, userId == null ? "unavailable" : userId,
                    errorType, traceId, spanId);
        } else if (userId != null) {
            logger.info("User operation {} operation={} user.id={} trace_id={} span_id={}",
                    event, operation, userId, traceId, spanId);
        } else {
            logger.info("User operation {} operation={} trace_id={} span_id={}",
                    event, operation, traceId, spanId);
        }
    }

    /**
     * Map entity to response DTO.
     */
    private UserResponse toResponse(User user) {
        return new UserResponse(user.getId(), user.getName(), user.getEmail());
    }
}
