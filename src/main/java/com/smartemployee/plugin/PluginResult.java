package com.smartemployee.plugin;

/**
 * Result of a plugin execution.
 */
public record PluginResult(
        boolean success,
        Object data,
        String errorMessage,
        long durationMs
) {
    public static PluginResult success(Object data, long durationMs) {
        return new PluginResult(true, data, null, durationMs);
    }

    public static PluginResult failure(String errorMessage, long durationMs) {
        return new PluginResult(false, null, errorMessage, durationMs);
    }
}
