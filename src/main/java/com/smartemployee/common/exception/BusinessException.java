package com.smartemployee.common.exception;

/**
 * 业务异常基类，所有领域异常的统一父类。
 * <p>
 * 携带三个关键信息：
 * <ul>
 *   <li><b>errorCode</b>：错误码枚举，决定 HTTP 状态码和 gRPC 状态码</li>
 *   <li><b>detail</b>：错误详情描述（如 "Node not found: step3"）</li>
 *   <li><b>traceId</b>：链路追踪 ID，用于关联同一请求的完整调用链</li>
 * </ul>
 * <p>
 * 子类包括：LlmException、PipelineException、PluginException、AuthException 等。
 */
public class BusinessException extends RuntimeException {

    /** 错误码枚举，决定 HTTP 状态码映射 */
    private final ErrorCode errorCode;
    /** 错误详情（如 "Node not found: step3"） */
    private final String detail;
    /** 链路追踪 ID，用于关联同一请求的完整调用链 */
    private final String traceId;

    public BusinessException(ErrorCode errorCode, String detail, String traceId) {
        super(errorCode.getMessage() + (detail != null ? ": " + detail : ""));
        this.errorCode = errorCode;
        this.detail = detail;
        this.traceId = traceId;
    }

    public BusinessException(ErrorCode errorCode, String detail, String traceId, Throwable cause) {
        super(errorCode.getMessage() + (detail != null ? ": " + detail : ""), cause);
        this.errorCode = errorCode;
        this.detail = detail;
        this.traceId = traceId;
    }

    public ErrorCode getErrorCode() {
        return errorCode;
    }

    public String getDetail() {
        return detail;
    }

    public String getTraceId() {
        return traceId;
    }
}
