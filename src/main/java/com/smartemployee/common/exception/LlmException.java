package com.smartemployee.common.exception;

/**
 * LLM-specific exception.
 */
public class LlmException extends BusinessException {

    public LlmException(ErrorCode code, String detail, String traceId) {
        super(code, detail, traceId);
    }

    public LlmException(ErrorCode code, String detail, String traceId, Throwable cause) {
        super(code, detail, traceId, cause);
    }
}
