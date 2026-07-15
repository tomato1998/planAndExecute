package com.smartemployee.lobster.model;

/**
 * Retry policy configuration for pipeline nodes.
 */
public record RetryPolicy(
        int max,
        BackoffType backoff,
        long initialMs
) {
    public static final RetryPolicy NO_RETRY = new RetryPolicy(0, BackoffType.FIXED, 0);

    /**
     * Calculate the delay for the given attempt number.
     */
    public long calculateDelay(int attempt) {
        if (backoff == BackoffType.EXPONENTIAL) {
            return initialMs * (long) Math.pow(2, attempt - 1);
        }
        return initialMs;
    }
}
