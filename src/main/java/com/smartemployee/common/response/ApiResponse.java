package com.smartemployee.common.response;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.smartemployee.common.exception.ErrorCode;

/**
 * Unified API response wrapper.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiResponse<T>(
        boolean success,
        int code,
        String message,
        String traceId,
        T data,
        ErrorDetail error
) {

    public static <T> ApiResponse<T> ok(T data, String traceId) {
        return new ApiResponse<>(true, 0, "OK", traceId, data, null);
    }

    public static <T> ApiResponse<T> error(ErrorCode code, String detail, String traceId) {
        return new ApiResponse<>(false, code.getCode(), code.getMessage(),
                traceId, null, new ErrorDetail(detail));
    }
}
