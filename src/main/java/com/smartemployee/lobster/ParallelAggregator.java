package com.smartemployee.lobster;

import com.smartemployee.agent.AgentContext;
import com.smartemployee.common.exception.ErrorCode;
import com.smartemployee.common.exception.PipelineException;
import com.smartemployee.lobster.model.PipelineNode;
import com.smartemployee.lobster.model.Status;
import com.smartemployee.observability.TraceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;

/**
 * 并行分支聚合器，管理 PARALLEL 节点的多分支并发执行。
 * <p>
 * 执行流程：
 * <ol>
 *   <li>并发启动所有分支节点（每个分支通过 executeFromNode 递归执行）</li>
 *   <li>使用 CompletableFuture.allOf 等待所有分支完成</li>
 *   <li>根据聚合策略处理结果：
 *     - <b>all_success</b>（默认）：任一分支失败则整体失败</li>
 *     - <b>partial_allowed</b>：允许部分失败，失败分支返回 null</li>
 *   </li>
 *   <li>返回 Map{branchId -> branchResult} 的聚合结果</li>
 * </ol>
 * <p>
 * 注意：分支执行中 pipeline 参数传 null，表示分支内不查找顺序后继。
 */
@Component
public class ParallelAggregator {

    private static final Logger log = LoggerFactory.getLogger(ParallelAggregator.class);

    /**
     * 并发执行所有分支并聚合结果。
     *
     * @param parallelNode PARALLEL 节点定义（包含 branches 和 aggregation 配置）
     * @param contextData  执行上下文数据总线
     * @param executions   各节点执行记录
     * @param executionId  本次执行 ID
     * @param ctx          Agent 上下文
     * @param executor     流水线执行器（用于递归执行分支节点）
     * @return Map{branchId -> branchResult} 聚合结果
     */
    public CompletableFuture<Map<String, Object>> executeParallel(
            PipelineNode parallelNode,
            Map<String, Object> contextData,
            Map<String, com.smartemployee.lobster.model.NodeExecution> executions,
            String executionId,
            AgentContext ctx,
            PipelineExecutor executor) {

        // 读取聚合策略，默认 all_success（任一分支失败则整体失败）
        String aggregation = parallelNode.aggregation() != null
                ? parallelNode.aggregation() : "all_success";

        List<PipelineNode> branches = parallelNode.branches();
        if (branches == null || branches.isEmpty()) {
            return CompletableFuture.completedFuture(Map.of());
        }

        log.debug("Executing parallel node '{}' with {} branches, aggregation={}",
                parallelNode.id(), branches.size(), aggregation);

        // 并发启动所有分支节点，每个分支独立执行（失败时返回包含异常的 BranchResult）
        List<CompletableFuture<BranchResult>> branchFutures = branches.stream()
                .map(branch -> executeBranch(branch, contextData, executions, executionId, ctx, executor)
                        .exceptionally(ex -> new BranchResult(branch.id(), null, ex.getCause())))
                .toList();

        // 等待所有分支完成后聚合结果
        return CompletableFuture.allOf(branchFutures.toArray(new CompletableFuture[0]))
                .thenApply(v -> {
                    List<BranchResult> results = branchFutures.stream()
                            .map(CompletableFuture::join)
                            .toList();

                    List<BranchResult> failed = results.stream()
                            .filter(r -> r.error() != null)
                            .toList();

                    // all_success 策略：任一分支失败则整体失败
                    if (!failed.isEmpty() && "all_success".equals(aggregation)) {
                        BranchResult firstFail = failed.get(0);
                        throw new PipelineException(ErrorCode.PLUGIN_EXECUTION_ERROR,
                                "Parallel branch failed: " + firstFail.branchId() + " - " + firstFail.error().getMessage(),
                                TraceContext.currentTraceId());
                    }

                    // 按分支 ID 聚合结果：Map{branchId -> branchResult}
                    Map<String, Object> aggregated = new HashMap<>();
                    for (BranchResult r : results) {
                        aggregated.put(r.branchId(), r.result());
                    }
                    return aggregated;
                });
    }

    /**
     * 执行单个分支节点。
     * pipeline 传 null 表示分支内不查找顺序后继（分支结束后由聚合器统一处理）。
     * 如果 executeFromNode 返回 null（分支目标节点），则从 contextData 中提取实际结果。
     */
    @SuppressWarnings("unchecked")
    private CompletableFuture<BranchResult> executeBranch(
            PipelineNode branch,
            Map<String, Object> contextData,
            Map<String, com.smartemployee.lobster.model.NodeExecution> executions,
            String executionId,
            AgentContext ctx,
            PipelineExecutor executor) {
        return executor.executeFromNode(null, branch, contextData, executions, executionId, ctx, Set.of())
                .thenApply(result -> {
                    // executeFromNode 可能返回 null（分支目标节点直接返回），
                    // 此时从 contextData["nodes"][branchId]["result"] 提取实际结果
                    Object branchResult = result;
                    if (branchResult == null) {
                        Map<String, Object> nodes = (Map<String, Object>) contextData.get("nodes");
                        if (nodes != null) {
                            Object stored = nodes.get(branch.id());
                            if (stored instanceof Map<?, ?> storedMap) {
                                branchResult = storedMap.get("result");
                            }
                        }
                    }
                    return new BranchResult(branch.id(), branchResult, null);
                });
    }

    private record BranchResult(String branchId, Object result, Throwable error) {}
}
