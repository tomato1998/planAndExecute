package com.smartemployee.lobster.model;

/**
 * Records the execution result of a single pipeline node.
 */
public record NodeExecution(
        String nodeId,
        Status status,
        Object result,
        String errorMessage,
        long startMs,
        long endMs,
        int retryCount
) {
    /**
     * Duration in milliseconds.
     */
    public long durationMs() {
        return endMs - startMs;
    }

    public boolean isSuccess() {
        return status == Status.SUCCESS;
    }
}
