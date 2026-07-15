package com.smartemployee.lobster;

import org.springframework.stereotype.Component;

import java.util.UUID;

/**
 * 幂等键生成器，为流水线执行和节点调用生成唯一标识。
 * <p>
 * 幂等机制确保：
 * - 同一次流水线执行有唯一 executionId
 * - 同一次重试的同一节点有相同的 nodeKey，插件可据此返回缓存结果而非重复执行
 */
@Component
public class IdempotencyKeyGenerator {

    /**
     * 生成唯一的流水线执行 ID。
     * 格式: "exec-" + UUID（无短横线）
     * 每次调用 generateExecutionId() 都会生成新 ID，保证不同执行之间不冲突。
     */
    public String generateExecutionId() {
        return "exec-" + UUID.randomUUID().toString().replace("-", "");
    }

    /**
     * 生成节点级幂等键。
     * 格式: executionId:nodeId:attempt
     * 同一次重试的相同 attempt 会生成相同键，插件可据此返回缓存结果。
     * 不同重试次数（attempt 不同）会生成不同键，确保重新执行。
     */
    public String nodeKey(String executionId, String nodeId, int attempt) {
        return executionId + ":" + nodeId + ":" + attempt;
    }
}
