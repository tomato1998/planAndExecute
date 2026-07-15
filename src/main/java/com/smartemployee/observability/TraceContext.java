package com.smartemployee.observability;

import org.slf4j.MDC;

import java.util.UUID;

/**
 * Trace context utilities for distributed tracing.
 * Uses MDC (Mapped Diagnostic Context) for thread-local trace ID propagation.
 */
public final class TraceContext {

    private static final String TRACE_ID_KEY = "traceId";

    private TraceContext() {}

    /**
     * Generate a new trace ID and set it in MDC.
     */
    public static String newTraceId() {
        String traceId = "trace-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16);
        MDC.put(TRACE_ID_KEY, traceId);
        return traceId;
    }

    /**
     * Get the current trace ID from MDC.
     */
    public static String currentTraceId() {
        return MDC.get(TRACE_ID_KEY);
    }

    /**
     * Set a specific trace ID in MDC.
     */
    public static void setTraceId(String traceId) {
        MDC.put(TRACE_ID_KEY, traceId);
    }

    /**
     * Clear the trace ID from MDC.
     */
    public static void clear() {
        MDC.remove(TRACE_ID_KEY);
    }
}
