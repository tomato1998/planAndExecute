package com.smartemployee.common.exception;

/**
 * Authentication/authorization exception.
 */
public class AuthException extends BusinessException {

    public AuthException(ErrorCode code, String detail, String traceId) {
        super(code, detail, traceId);
    }

    public AuthException(ErrorCode code, String detail, String traceId, Throwable cause) {
        super(code, detail, traceId, cause);
    }
}
