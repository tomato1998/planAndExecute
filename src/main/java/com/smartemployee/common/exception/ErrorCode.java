package com.smartemployee.common.exception;

import org.springframework.http.HttpStatus;

/**
 * 统一错误码枚举。
 * <p>
 * 错误码分段规则：
 * <ul>
 *   <li>1xxxx - 通用错误（内部错误、参数无效、未授权、禁止访问、限流）</li>
 *   <li>2xxxx - 流水线错误（解析失败、节点未找到、超时、表达式错误、审批拒绝）</li>
 *   <li>3xxxx - 插件错误（插件未找到、执行失败、超时）</li>
 *   <li>4xxxx - Agent 错误（Agent 未找到、执行失败）</li>
 *   <li>5xxxx - LLM 错误（调用失败、限流、生成无效）</li>
 *   <li>6xxxx - 会话错误（会话未找到、会话过期）</li>
 * </ul>
 * <p>
 * 每个错误码关联一个 HTTP 状态码，用于 REST API 响应和 gRPC 状态码映射。
 */
public enum ErrorCode {

    // === 通用错误 (1xxxx) ===
    INTERNAL_ERROR(10000, "Internal error", HttpStatus.INTERNAL_SERVER_ERROR),
    PARAM_INVALID(10001, "Invalid parameter", HttpStatus.BAD_REQUEST),
    UNAUTHORIZED(10002, "Unauthorized", HttpStatus.UNAUTHORIZED),
    FORBIDDEN(10003, "Forbidden", HttpStatus.FORBIDDEN),
    RATE_LIMITED(10004, "Rate limited", HttpStatus.TOO_MANY_REQUESTS),

    // === 流水线错误 (2xxxx) ===
    PIPELINE_PARSE_ERROR(20001, "Pipeline parse failed", HttpStatus.BAD_REQUEST),
    PIPELINE_NODE_NOT_FOUND(20002, "Pipeline node not found", HttpStatus.BAD_REQUEST),
    PIPELINE_TIMEOUT(20003, "Pipeline timeout", HttpStatus.REQUEST_TIMEOUT),
    PIPELINE_EXPRESSION_ERROR(20004, "Expression evaluation failed", HttpStatus.BAD_REQUEST),
    PIPELINE_APPROVAL_REJECTED(20005, "Approval rejected", HttpStatus.OK),

    // === 插件错误 (3xxxx) ===
    PLUGIN_NOT_FOUND(30001, "Plugin not found", HttpStatus.NOT_FOUND),
    PLUGIN_EXECUTION_ERROR(30002, "Plugin execution failed", HttpStatus.INTERNAL_SERVER_ERROR),
    PLUGIN_TIMEOUT(30003, "Plugin timeout", HttpStatus.REQUEST_TIMEOUT),

    // === Agent 错误 (4xxxx) ===
    AGENT_NOT_FOUND(40001, "Agent not found", HttpStatus.NOT_FOUND),
    AGENT_EXECUTION_ERROR(40002, "Agent execution failed", HttpStatus.INTERNAL_SERVER_ERROR),

    // === LLM 错误 (5xxxx) ===
    LLM_CALL_FAILED(50001, "LLM call failed", HttpStatus.SERVICE_UNAVAILABLE),
    LLM_RATE_LIMITED(50002, "LLM rate limited", HttpStatus.TOO_MANY_REQUESTS),
    LLM_GENERATION_INVALID(50003, "LLM generation invalid", HttpStatus.INTERNAL_SERVER_ERROR),

    // === 会话错误 (6xxxx) ===
    SESSION_NOT_FOUND(60001, "Session not found", HttpStatus.NOT_FOUND),
    SESSION_EXPIRED(60002, "Session expired", HttpStatus.UNAUTHORIZED);

    private final int code;
    private final String message;
    private final HttpStatus httpStatus;

    ErrorCode(int code, String message, HttpStatus httpStatus) {
        this.code = code;
        this.message = message;
        this.httpStatus = httpStatus;
    }

    public int getCode() {
        return code;
    }

    public String getMessage() {
        return message;
    }

    public HttpStatus getHttpStatus() {
        return httpStatus;
    }
}
