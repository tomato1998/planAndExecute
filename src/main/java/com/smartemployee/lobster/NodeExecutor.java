package com.smartemployee.lobster;

import com.smartemployee.agent.AgentContext;
import com.smartemployee.common.exception.BusinessException;
import com.smartemployee.common.exception.ErrorCode;
import com.smartemployee.common.exception.PluginException;
import com.smartemployee.lobster.model.*;
import com.smartemployee.plugin.Plugin;
import com.smartemployee.plugin.PluginContext;
import com.smartemployee.plugin.PluginRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.concurrent.*;

/**
 * 单节点执行器，负责 TOOL 节点的实际插件调用。
 * <p>
 * 核心能力：
 * <ul>
 *   <li><b>插件调用</b>：根据节点 tool 字段从 PluginRegistry 查找对应插件并执行</li>
 *   <li><b>变量解析</b>：通过 VariableResolver 将 params 中的 {@code ${xxx}} 占位符替换为实际值</li>
 *   <li><b>重试机制</b>：支持固定间隔和指数退避两种策略，每次重试使用不同的幂等键</li>
 *   <li><b>超时控制</b>：通过 CompletableFuture.orTimeout() 实现插件执行超时保护</li>
 *   <li><b>幂等保证</b>：每次重试生成不同的幂等键（executionId:nodeId:attempt）</li>
 * </ul>
 */
@Component
public class NodeExecutor {

    private static final Logger log = LoggerFactory.getLogger(NodeExecutor.class);

    /** 插件专用线程池，与流水线编排线程池隔离 */
    private final ExecutorService pluginPool;
    /** 插件注册表，按 capability 名称查找插件 */
    private final PluginRegistry pluginRegistry;
    /** 变量解析器，批量将 params 中的 ${xxx} 替换为实际值 */
    private final VariableResolver variableResolver;
    /** 幂等键生成器，为每次执行生成唯一标识 */
    private final IdempotencyKeyGenerator idempotencyGen;

    public NodeExecutor(
            @Qualifier("pluginExecutorPool") ExecutorService pluginPool,
            PluginRegistry pluginRegistry,
            VariableResolver variableResolver,
            IdempotencyKeyGenerator idempotencyGen) {
        this.pluginPool = pluginPool;
        this.pluginRegistry = pluginRegistry;
        this.variableResolver = variableResolver;
        this.idempotencyGen = idempotencyGen;
    }

    /**
     * 执行 TOOL 节点。
     * <p>
     * 流程：
     * 1. 解析节点参数中的 ${xxx} 变量占位符为实际值
     * 2. 从插件注册表查找 tool 对应的插件
     * 3. 在 pluginPool 线程池中异步执行插件
     * 4. 应用超时和重试策略
     */
    public CompletableFuture<Object> executeToolNode(
            PipelineNode node,
            Map<String, Object> contextData,
            String executionId,
            AgentContext ctx) {

        // 将参数中的 ${nodes.step1.result.xxx} 等占位符替换为实际值
        Map<String, Object> resolvedParams = variableResolver.resolveAll(node.params(), contextData);
        return executeWithRetry(node, resolvedParams, executionId, 1, ctx);
    }

    /**
     * 带重试的插件执行。
     * 每次重试生成不同的幂等键（attempt 不同），避免重复执行。
     * 重试前根据策略计算等待时间（fixed=固定间隔, exponential=指数退避）。
     * <p>
     * 不可重试的异常：PARAM_INVALID、FORBIDDEN、PLUGIN_NOT_FOUND（确定性错误，重试无意义）。
     */
    private CompletableFuture<Object> executeWithRetry(
            PipelineNode node,
            Map<String, Object> params,
            String executionId,
            int attempt,
            AgentContext ctx) {

        // 生成本次尝试的幂等键（格式: executionId:nodeId:attempt）
        String idempotencyKey = idempotencyGen.nodeKey(executionId, node.id(), attempt);

        // 根据 tool 名称查找插件
        Plugin plugin = pluginRegistry.getPlugin(node.tool());
        if (plugin == null) {
            return CompletableFuture.failedFuture(
                    new PluginException(ErrorCode.PLUGIN_NOT_FOUND, node.tool(), ctx.traceId()));
        }

        // 构造插件执行上下文，包含幂等键、traceId、sessionId、用户信息
        PluginContext pluginCtx = ctx.toPluginContext().withIdempotencyKey(idempotencyKey);

        // 在 pluginPool 线程池中异步执行插件
        CompletableFuture<Object> future = CompletableFuture.supplyAsync(() ->
                plugin.execute(node.tool(), params, pluginCtx).join(),
                pluginPool
        );

        // 应用超时保护 + 异常处理（重试或终止）
        return future.orTimeout(node.timeout().toMillis(), TimeUnit.MILLISECONDS)
                .exceptionally(ex -> {
                    Throwable cause = ex instanceof CompletionException ? ex.getCause() : ex;

                    if (cause instanceof TimeoutException) {
                        throw new PluginException(ErrorCode.PLUGIN_TIMEOUT,
                                node.tool(), ctx.traceId());
                    }

                    RetryPolicy retry = node.retry() != null ? node.retry() : RetryPolicy.NO_RETRY;
                    if (attempt <= retry.max() && isRetryable(cause)) {
                        long delay = retry.calculateDelay(attempt);
                        log.warn("Retrying node '{}' attempt {}/{}, delay={}ms",
                                node.id(), attempt, retry.max(), delay);
                        try {
                            Thread.sleep(delay);
                        } catch (InterruptedException ignored) {
                            Thread.currentThread().interrupt();
                        }
                        return executeWithRetry(node, params, executionId, attempt + 1, ctx).join();
                    }

                    if (cause instanceof BusinessException be) {
                        throw be;
                    }
                    throw new PluginException(ErrorCode.PLUGIN_EXECUTION_ERROR,
                            node.tool() + ": " + cause.getMessage(), ctx.traceId(), cause);
                });
    }

    /**
     * 判断异常是否可重试。
     * 确定性错误（参数无效、权限不足、插件不存在）不可重试。
     */
    private boolean isRetryable(Throwable ex) {
        if (ex instanceof BusinessException be) {
            ErrorCode code = be.getErrorCode();
            return code != ErrorCode.PARAM_INVALID
                    && code != ErrorCode.FORBIDDEN
                    && code != ErrorCode.PLUGIN_NOT_FOUND;
        }
        return true;
    }
}
