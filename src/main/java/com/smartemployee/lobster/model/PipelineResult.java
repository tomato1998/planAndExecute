package com.smartemployee.lobster.model;

import java.util.Map;

/**
 * Result of a pipeline execution.
 */
public record PipelineResult(
        Status status,
        Object output,
        String errorMessage,
        long durationMs,
        Map<String, NodeExecution> nodeExecutions
) {
    public boolean isSuccess() {
        return status == Status.SUCCESS;
    }
}
