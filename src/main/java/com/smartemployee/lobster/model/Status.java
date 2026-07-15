package com.smartemployee.lobster.model;

/**
 * Execution status for pipeline and node results.
 */
public enum Status {
    SUCCESS,
    FAILED,
    TIMEOUT,
    SKIPPED,
    PENDING,
    RUNNING
}
