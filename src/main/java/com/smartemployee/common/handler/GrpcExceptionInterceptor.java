package com.smartemployee.common.handler;

import com.smartemployee.common.exception.BusinessException;
import io.grpc.Metadata;
import io.grpc.Status;
import net.devh.boot.grpc.server.advice.GrpcAdvice;
import net.devh.boot.grpc.server.advice.GrpcExceptionHandler;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * gRPC 全局异常拦截器。
 * <p>
 * 将 BusinessException 转换为 gRPC Status 码，映射规则：
 * <ul>
 *   <li>BAD_REQUEST → INVALID_ARGUMENT</li>
 *   <li>NOT_FOUND → NOT_FOUND</li>
 *   <li>UNAUTHORIZED → UNAUTHENTICATED</li>
 *   <li>FORBIDDEN → PERMISSION_DENIED</li>
 *   <li>TOO_MANY_REQUESTS → RESOURCE_EXHAUSTED</li>
 *   <li>REQUEST_TIMEOUT → DEADLINE_EXCEEDED</li>
 *   <li>SERVICE_UNAVAILABLE → UNAVAILABLE</li>
 *   <li>其他 → INTERNAL</li>
 * </ul>
 */
@GrpcAdvice
public class GrpcExceptionInterceptor {

    private static final Logger log = LoggerFactory.getLogger(GrpcExceptionInterceptor.class);

    /**
     * 处理业务异常：根据 ErrorCode 的 HTTP 状态码映射到对应的 gRPC 状态码。
     * 返回格式: "errorCode:message"（如 "20001:Pipeline parse failed"）。
     */
    @GrpcExceptionHandler(BusinessException.class)
    public Status handleBusiness(BusinessException ex) {
        log.warn("gRPC business exception: code={}, detail={}, traceId={}",
                ex.getErrorCode().getCode(), ex.getDetail(), ex.getTraceId());

        Status.Code code = switch (ex.getErrorCode().getHttpStatus()) {
            case BAD_REQUEST -> Status.Code.INVALID_ARGUMENT;
            case NOT_FOUND -> Status.Code.NOT_FOUND;
            case UNAUTHORIZED -> Status.Code.UNAUTHENTICATED;
            case FORBIDDEN -> Status.Code.PERMISSION_DENIED;
            case TOO_MANY_REQUESTS -> Status.Code.RESOURCE_EXHAUSTED;
            case REQUEST_TIMEOUT -> Status.Code.DEADLINE_EXCEEDED;
            case SERVICE_UNAVAILABLE -> Status.Code.UNAVAILABLE;
            default -> Status.Code.INTERNAL;
        };
        return Status.fromCode(code)
                .withDescription(ex.getErrorCode().getCode() + ":" + ex.getMessage());
    }

    /**
     * 处理未知异常：记录错误日志，返回 INTERNAL 状态。
     */
    @GrpcExceptionHandler(Exception.class)
    public Status handleUnknown(Exception ex) {
        log.error("gRPC unknown exception", ex);
        return Status.INTERNAL.withDescription("Internal error: " + ex.getMessage());
    }
}
