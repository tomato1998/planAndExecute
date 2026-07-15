package com.smartemployee.common.handler;

import com.smartemployee.common.exception.BusinessException;
import com.smartemployee.common.exception.ErrorCode;
import com.smartemployee.common.response.ApiResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * REST 全局异常拦截器。
 * <p>
 * 将 BusinessException 转换为统一的 ApiResponse 格式返回给客户端，
 * 包含 errorCode、detail、traceId 等信息。
 * 未知异常统一返回 500 + INTERNAL_ERROR 错误码。
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /**
     * 处理业务异常：根据 ErrorCode 返回对应的 HTTP 状态码和统一错误响应。
     */
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ApiResponse<Void>> handleBusiness(BusinessException ex) {
        log.warn("Business exception: code={}, detail={}, traceId={}",
                ex.getErrorCode().getCode(), ex.getDetail(), ex.getTraceId());
        return ResponseEntity.status(ex.getErrorCode().getHttpStatus())
                .body(ApiResponse.error(ex.getErrorCode(), ex.getDetail(), ex.getTraceId()));
    }

    /**
     * 处理未知异常：记录错误日志，返回 500 + INTERNAL_ERROR。
     * 从 MDC 中提取 traceId 用于关联日志。
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Void>> handleUnknown(Exception ex) {
        String traceId = MDC.get("traceId");
        log.error("Unknown exception: traceId={}", traceId, ex);
        return ResponseEntity.status(500)
                .body(ApiResponse.error(ErrorCode.INTERNAL_ERROR, ex.getMessage(), traceId));
    }
}
