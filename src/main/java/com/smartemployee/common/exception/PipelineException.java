package com.smartemployee.common.exception;

/**
 * Pipeline-specific exception.
 */
public class PipelineException extends BusinessException {

    public PipelineException(ErrorCode code, String detail, String traceId) {
        super(code, detail, traceId);
    }

    public PipelineException(ErrorCode code, String detail, String traceId, Throwable cause) {
        super(code, detail, traceId, cause);
    }
}
