package com.smartemployee.observability;

/**
 * Represents a single step/node trace in the pipeline execution.
 */
public record StepTrace(
        String nodeId,
        String nodeType,
        String status,
        long startMs,
        long endMs,
        String inputSummary,
        String outputSummary,
        String errorMessage
) {
    public long durationMs() {
        return endMs - startMs;
    }
}
