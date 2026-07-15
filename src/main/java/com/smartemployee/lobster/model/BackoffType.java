package com.smartemployee.lobster.model;

/**
 * Retry backoff strategy.
 */
public enum BackoffType {
    /** Fixed delay between retries */
    FIXED,
    /** Exponential backoff */
    EXPONENTIAL
}
