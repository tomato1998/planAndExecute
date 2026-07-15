package com.smartemployee.common.exception;

/**
 * Plugin-specific exception.
 */
public class PluginException extends BusinessException {

    public PluginException(ErrorCode code, String detail, String traceId) {
        super(code, detail, traceId);
    }

    public PluginException(ErrorCode code, String detail, String traceId, Throwable cause) {
        super(code, detail, traceId, cause);
    }
}
