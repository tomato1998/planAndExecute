package com.smartemployee.lobster;

import com.smartemployee.agent.AgentContext;
import com.smartemployee.common.exception.BusinessException;
import com.smartemployee.common.exception.ErrorCode;
import com.smartemployee.lobster.model.PipelineNode;
import com.smartemployee.observability.TraceContext;
import com.smartemployee.security.UserPrincipal;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.*;

/**
 * 人工审批闸点，管理 APPROVAL 节点的等待/审批/超时逻辑。
 * <p>
 * 核心设计：
 * <ul>
 *   <li><b>Redis 持久化</b>：审批状态存入 Redis，服务重启后可恢复</li>
 *   <li><b>超时自动拒绝</b>：超过默认超时时间（30分钟）未完成则自动拒绝</li>
 *   <li><b>异步挂起</b>：通过 CompletableFuture 挂起流水线执行，等待审批回调</li>
 * </ul>
 * <p>
 * 审批流程：
 * 1. 流水线执行到 APPROVAL 节点时，创建审批记录存入 Redis
 * 2. 通过 gRPC/WebSocket 通知用户（待实现）
 * 3. 挂起流水线，等待 resolveApproval() 回调
 * 4. 用户通过 API 审批/拒绝，解除挂起继续执行
 */
@Component
public class ApprovalGate {

    private static final Logger log = LoggerFactory.getLogger(ApprovalGate.class);

    /** Redis 模板，用于审批状态持久化 */
    private final RedisTemplate<String, Object> redis;
    /** 内存中的待审批任务表（key=审批键, value=Future+定时超时） */
    private final Map<String, PendingApproval> pendingApprovals = new ConcurrentHashMap<>();
    /** 超时调度器，用于定时触发超时自动拒绝 */
    private final ScheduledExecutorService scheduler = Executors.newScheduledThreadPool(2);
    /** 默认超时时间，通过配置 lobster.approval-timeout 设置，默认 30 分钟 */
    private final Duration defaultTimeout;

    public ApprovalGate(RedisTemplate<String, Object> redis,
                        @Value("${lobster.approval-timeout:30m}") Duration defaultTimeout) {
        this.redis = redis;
        this.defaultTimeout = defaultTimeout;
    }

    /**
     * 开启审批闸点，等待人工确认。
     * <p>
     * 流程：
     * 1. 创建审批记录存入 Redis（含 executionId、traceId、超时时间）
     * 2. 创建 CompletableFuture 挂起流水线执行
     * 3. 注册定时任务，超时后自动拒绝并解除挂起
     *
     * @param node        APPROVAL 节点定义
     * @param executionId 流水线执行 ID
     * @param ctx         Agent 上下文
     * @return 异步结果：true=审批通过, false=审批拒绝或超时
     */
    public CompletableFuture<Boolean> waitForApproval(PipelineNode node, String executionId, AgentContext ctx) {
        String approvalKey = "approval:" + executionId + ":" + node.id();
        long timeoutMinutes = defaultTimeout.toMinutes();

        // 1. 将审批记录存入 Redis（服务重启后可恢复）
        ApprovalRecord record = new ApprovalRecord(
                executionId, node.id(), ctx.traceId(), ctx.sessionId(),
                node.errorMessage() != null ? node.errorMessage() : "Please confirm to continue",
                Instant.now(), Instant.now().plus(Duration.ofMinutes(timeoutMinutes))
        );
        redis.opsForValue().set(approvalKey, record, Duration.ofMinutes(timeoutMinutes));

        log.info("Approval gate opened: key={}, message={}", approvalKey, record.message());

        // 2. 通知用户审批（通过 gRPC 流或 WebSocket）—— TODO 待实现
        // TODO: Push approval notification to user

        // 3. 创建 CompletableFuture 挂起流水线，等待审批回调
        CompletableFuture<Boolean> future = new CompletableFuture<>();

        // 4. 注册超时定时任务，超时后自动拒绝并解除挂起
        ScheduledFuture<?> timeout = scheduler.schedule(() -> {
            redis.delete(approvalKey);
            pendingApprovals.remove(approvalKey);
            future.complete(false);
            log.info("Approval auto-rejected (timeout): {}", approvalKey);
        }, timeoutMinutes, TimeUnit.MINUTES);

        pendingApprovals.put(approvalKey, new PendingApproval(future, timeout));
        return future;
    }

    /**
     * 审批回调接口，由 REST/gRPC 控制器调用。
     * 解除挂起并继续/终止流水线执行。
     *
     * @param executionId 流水线执行 ID
     * @param nodeId      APPROVAL 节点 ID
     * @param approved    true=通过, false=拒绝
     * @param approver    审批人信息
     * @return 审批结果
     */
    public boolean resolveApproval(String executionId, String nodeId, boolean approved, UserPrincipal approver) {
        String approvalKey = "approval:" + executionId + ":" + nodeId;
        PendingApproval pending = pendingApprovals.get(approvalKey);
        if (pending == null) {
            throw new BusinessException(ErrorCode.PIPELINE_TIMEOUT,
                    "Approval task not found or expired", null);
        }

        redis.delete(approvalKey);
        pending.timeout().cancel(false);
        pendingApprovals.remove(approvalKey);
        pending.future().complete(approved);

        log.info("Approval resolved: executionId={}, node={}, approved={}, approver={}",
                executionId, nodeId, approved, approver.userId());
        return approved;
    }

    /**
     * 服务重启后恢复待审批任务。
     * 扫描 Redis 中所有 "approval:*" 键，重新创建 Future 和超时定时任务。
     * 已过期的审批记录直接清理。
     */
    public void restorePendingApprovals() {
        Set<String> keys = redis.keys("approval:*");
        if (keys == null) return;

        for (String key : keys) {
            ApprovalRecord record = (ApprovalRecord) redis.opsForValue().get(key);
            if (record != null && record.expireAt().isAfter(Instant.now())) {
                CompletableFuture<Boolean> future = new CompletableFuture<>();
                Duration remaining = Duration.between(Instant.now(), record.expireAt());
                ScheduledFuture<?> timeout = scheduler.schedule(() -> {
                    redis.delete(key);
                    pendingApprovals.remove(key);
                    future.complete(false);
                }, remaining.toMinutes(), TimeUnit.MINUTES);
                pendingApprovals.put(key, new PendingApproval(future, timeout));
                log.info("Restored pending approval: {}", key);
            } else {
                redis.delete(key); // Expired, clean up
            }
        }
    }

    /**
     * 检查指定执行 ID + 节点 ID 是否有待审批任务。
     */
    public boolean hasPendingApproval(String executionId, String nodeId) {
        String approvalKey = "approval:" + executionId + ":" + nodeId;
        return pendingApprovals.containsKey(approvalKey);
    }

    /** 内存中的待审批任务：future=流水线挂起点, timeout=超时定时任务 */
    private record PendingApproval(CompletableFuture<Boolean> future, ScheduledFuture<?> timeout) {}

    /** Redis 持久化的审批记录：包含执行上下文和过期时间 */

    private record ApprovalRecord(
            String executionId,
            String nodeId,
            String traceId,
            String sessionId,
            String message,
            Instant createdAt,
            Instant expireAt
    ) {}
}
