package com.smartemployee.plugin;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * 插件接口，定义工具能力的提供者。
 * <p>
 * 插件是流水线 TOOL 节点的执行单元，每个插件包含：
 * - <b>metadata()</b>：插件元数据（名称、版本、能力列表、权限要求）
 * - <b>execute()</b>：执行具体能力（如 "crm.sales.query"）
 * - <b>healthCheck()</b>：健康检查（用于监控和故障发现）
 * <p>
 * 插件在启动时由 PluginManager 自动发现并注册到 PluginRegistry。
 */
public interface Plugin {

    /**
     * 获取插件元数据，包含名称、版本、能力列表和权限要求。
     */
    PluginMetadata metadata();

    /**
     * 执行指定能力。
     *
     * @param capability 能力标识符（如 "crm.sales.query"、"http.post"）
     * @param params     已解析的参数（${xxx} 已替换为实际值）
     * @param ctx        插件执行上下文（含幂等键、traceId、sessionId、用户信息）
     * @return 异步执行结果
     */
    CompletableFuture<Object> execute(String capability, java.util.Map<String, Object> params, PluginContext ctx);

    /**
     * 插件健康检查，用于监控插件可用性。
     * @return true=健康, false=异常
     */
    boolean healthCheck();
}
