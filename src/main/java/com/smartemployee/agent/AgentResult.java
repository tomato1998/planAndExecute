package com.smartemployee.agent;

/**
 * Result from an agent execution.
 */
public record AgentResult(
        boolean success,
        String response,
        Object data,
        long durationMs
) {
    public static AgentResult success(String response, Object data, long durationMs) {
        return new AgentResult(true, response, data, durationMs);
    }

    public static AgentResult failure(String response, long durationMs) {
        return new AgentResult(false, response, null, durationMs);
    }
}
