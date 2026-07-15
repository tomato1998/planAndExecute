package com.smartemployee.lobster;

import com.smartemployee.agent.AgentContext;
import com.smartemployee.agent.AgentRegistry;
import com.smartemployee.agent.AgentResult;
import com.smartemployee.agent.DomainAgent;
import com.smartemployee.common.exception.BusinessException;
import com.smartemployee.common.exception.ErrorCode;
import com.smartemployee.common.exception.PipelineException;
import com.smartemployee.config.LlmConfig;
import com.smartemployee.llm.LlmClient;
import com.smartemployee.lobster.model.*;
import com.smartemployee.observability.TraceCollector;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.concurrent.*;

/**
 * Lobster 流水线核心编排器。
 * <p>
 * 负责驱动流水线节点按正确顺序执行，支持以下七种节点类型：
 * <ul>
 *   <li><b>TOOL</b>     - 工具/插件调用节点，调用具体插件的 capability 并获取结果</li>
 *   <li><b>CONDITION</b> - 条件分支节点，根据 SpEL 表达式求值结果跳转</li>
 *   <li><b>PARALLEL</b>  - 并行执行节点，同时执行多个分支并聚合结果</li>
 *   <li><b>APPROVAL</b>  - 人工审批闸点，等待人工确认后继续</li>
 *   <li><b>ERROR</b>     - 错误终止节点，立即抛出异常终止流水线</li>
 *   <li><b>THINK</b>     - LLM 动态决策节点，调用大模型根据前序结果判断后续执行路径</li>
 *   <li><b>AGENT</b>     - Agent 调用节点，将子任务委派给另一个领域 Agent 执行</li>
 * </ul>
 * <p>
 * 使用独立的线程池（pipelineExecutorPool）避免与其他模块争用线程资源。
 * <p>
 * 执行模型：基于 CompletableFuture 链式异步调用，每个节点执行完后将结果写入
 * contextData（ConcurrentHashMap），后续节点可通过 ${nodes.<id>.result.xxx} 引用前序结果。
 */
@Component
public class PipelineExecutor {

    private static final Logger log = LoggerFactory.getLogger(PipelineExecutor.class);

    /** 流水线专用线程池，与插件/LLM 线程池隔离 */
    private final ExecutorService pipelinePool;
    /** 单节点执行器，负责 TOOL 节点的实际插件调用（含重试、超时、幂等） */
    private final NodeExecutor nodeExecutor;
    /** 表达式求值器，支持 SpEL + ${} 变量插值 */
    private final ExpressionEvaluator expressionEvaluator;
    /** 并行分支聚合器，管理 PARALLEL 节点的多分支并发执行 */
    private final ParallelAggregator parallelAggregator;
    /** 审批闸点，管理 APPROVAL 节点的等待/审批/超时逻辑 */
    private final ApprovalGate approvalGate;
    /** 幂等键生成器，为每次执行生成唯一的 executionId 和 nodeKey */
    private final IdempotencyKeyGenerator idempotencyGen;
    /** 链路追踪收集器 */
    private final TraceCollector traceCollector;
    /** LLM 客户端，用于 THINK 节点的动态决策调用 */
    private final LlmClient llmClient;
    /** JSON 解析器，用于解析 THINK 节点 LLM 响应 */
    private final ObjectMapper objectMapper;
    /** Agent 注册表，用于 AGENT 节点委派子任务给其他领域 Agent */
    private final AgentRegistry agentRegistry;

    public PipelineExecutor(
            @Qualifier("pipelineExecutorPool") ExecutorService pipelinePool,
            NodeExecutor nodeExecutor,
            ExpressionEvaluator expressionEvaluator,
            ParallelAggregator parallelAggregator,
            ApprovalGate approvalGate,
            IdempotencyKeyGenerator idempotencyGen,
            TraceCollector traceCollector,
            LlmClient llmClient,
            ObjectMapper objectMapper,
            AgentRegistry agentRegistry) {
        this.pipelinePool = pipelinePool;
        this.nodeExecutor = nodeExecutor;
        this.expressionEvaluator = expressionEvaluator;
        this.parallelAggregator = parallelAggregator;
        this.approvalGate = approvalGate;
        this.idempotencyGen = idempotencyGen;
        this.traceCollector = traceCollector;
        this.llmClient = llmClient;
        this.objectMapper = objectMapper;
        this.agentRegistry = agentRegistry;
    }

    /**
     * 执行一条流水线。
     * <p>
     * 执行流程：
     * 1. 初始化执行上下文 contextData（含 input 和 nodes 两个 Map）
     * 2. 收集所有 CONDITION 节点的分支目标 ID（防止跳转后顺序穿透）
     * 3. 从入口节点开始，通过 executeFromNode 递归驱动节点链式执行
     * 4. 执行完成后通过 output 表达式提取最终输出
     *
     * @param pipeline 解析好的流水线定义
     * @param input    外部传入的输入参数（如用户请求参数）
     * @param ctx      Agent 执行上下文（含 traceId、sessionId、用户信息）
     * @return 异步执行结果，包含状态、输出、各节点执行详情
     */
    public CompletableFuture<PipelineResult> execute(
            Pipeline pipeline, Map<String, Object> input, AgentContext ctx) {

        // 1. 生成唯一执行 ID，用于幂等去重和链路追踪
        String executionId = idempotencyGen.generateExecutionId();
        long startTime = System.currentTimeMillis();

        // 2. 初始化执行上下文：contextData 是整条流水线的数据总线
        //    - "input": 外部传入的原始输入参数
        //    - "nodes": 各节点执行结果的存储（key=nodeId, value={result: 节点输出}）
        Map<String, Object> contextData = new ConcurrentHashMap<>();
        contextData.put("input", input);
        contextData.put("nodes", new ConcurrentHashMap<>());

        // 各节点的执行记录（状态、结果、耗时等）
        Map<String, NodeExecution> executions = new ConcurrentHashMap<>();

        // 3. 收集分支目标节点 ID —— 解决「条件跳转后顺序穿透」问题
        //    例如 CONDITION 跳转到 step-format 后，不应继续顺序执行 step-upgrade
        //    被标记为分支目标的节点执行完后直接返回，不再 findAndExecuteNext
        // CONDITION 和 THINK 节点都有 onTrue/onFalse 分支目标，需要收集防止顺序穿透
        Set<String> branchTargets = new HashSet<>();
        for (PipelineNode n : pipeline.nodes()) {
            if (n.type() == NodeType.CONDITION || n.type() == NodeType.THINK) {
                if (n.onTrue() != null) branchTargets.add(n.onTrue());
                if (n.onFalse() != null) branchTargets.add(n.onFalse());
            }
        }

        log.info("Starting pipeline '{}' execution: {}", pipeline.name(), executionId);

        // 4. 查找入口节点（没有 dependsOn 依赖的节点，通常为数组第一个）
        List<PipelineNode> entryNodes = pipeline.nodes().stream()
                .filter(n -> n.dependsOn() == null || n.dependsOn().isEmpty())
                .toList();

        if (entryNodes.isEmpty()) {
            return CompletableFuture.completedFuture(new PipelineResult(
                    Status.FAILED, null, "No entry nodes found", 0, executions));
        }

        // 5. 从入口节点开始链式执行。try-catch 捕获同步异常（如 ERROR 节点直接抛出）
        CompletableFuture<Object> chain;
        try {
            chain = executeFromNode(pipeline, entryNodes.get(0), contextData, executions, executionId, ctx, branchTargets);
        } catch (Exception e) {
            // 同步异常（在 CompletableFuture 链建立前就逃逸的异常）
            // 例如 ERROR 节点同步抛出 PipelineException
            long duration = System.currentTimeMillis() - startTime;
            Throwable cause = e instanceof CompletionException ? e.getCause() : e;
            Status status = cause instanceof BusinessException be
                    ? mapToStatus(be.getErrorCode()) : Status.FAILED;
            log.error("Pipeline '{}' failed: {}", pipeline.name(), cause.getMessage());
            traceCollector.recordPipelineComplete(executionId, status, duration);
            return CompletableFuture.completedFuture(
                    new PipelineResult(status, null, cause.getMessage(), duration, executions));
        }

        // 6. 异步执行链完成后，通过 output 表达式提取最终输出
        //    例如 output="${nodes.step3.result}" 会解析为 step3 节点的执行结果
        return chain
                .thenApplyAsync(result -> {
                    long duration = System.currentTimeMillis() - startTime;
                    Object output = pipeline.output() != null
                            ? expressionEvaluator.evaluate(pipeline.output(), contextData)
                            : result;
                    log.info("Pipeline '{}' completed in {}ms", pipeline.name(), duration);
                    traceCollector.recordPipelineComplete(executionId, Status.SUCCESS, duration);
                    return new PipelineResult(Status.SUCCESS, output, null, duration, executions);
                }, pipelinePool)
                .exceptionally(ex -> {
                    long duration = System.currentTimeMillis() - startTime;
                    Throwable cause = ex instanceof CompletionException ? ex.getCause() : ex;
                    Status status = cause instanceof BusinessException be
                            ? mapToStatus(be.getErrorCode()) : Status.FAILED;
                    log.error("Pipeline '{}' failed: {}", pipeline.name(), cause.getMessage());
                    traceCollector.recordPipelineComplete(executionId, status, duration);
                    return new PipelineResult(status, null, cause.getMessage(), duration, executions);
                });
    }

    /**
     * 从指定节点开始递归执行，是流水线驱动的核心方法。
     * <p>
     * 根据节点类型分派到不同的执行策略：
     * - TOOL:     调用插件执行，结果存入 contextData，然后继续下一节点
     * - CONDITION: 求值条件表达式，跳转到 on_true/on_false 目标节点
     * - PARALLEL:  并行执行所有分支，聚合结果后继续
     * - APPROVAL:  等待人工审批，审批通过后继续
     * - ERROR:     立即抛出异常终止流水线
     * - THINK:     调用 LLM 进行动态决策，根据 decision 跳转分支
     * - AGENT:     委派子任务给另一个领域 Agent 执行，结果存入 contextData
     * <p>
     * 分支目标保护机制：如果当前节点是某个 CONDITION 的跳转目标（isBranchTarget=true），
     * 执行完后直接返回，不再调用 findAndExecuteNext，避免穿透到其他分支的节点。
     *
     * @param pipeline      流水线定义（并行分支内传 null，表示不查找后续节点）
     * @param node          当前要执行的节点
     * @param contextData   执行上下文数据总线
     * @param executions    各节点执行记录
     * @param executionId   本次执行 ID
     * @param ctx           Agent 上下文
     * @param branchTargets 分支目标节点 ID 集合
     * @return 异步执行结果
     */
    CompletableFuture<Object> executeFromNode(
            Pipeline pipeline, PipelineNode node,
            Map<String, Object> contextData,
            Map<String, NodeExecution> executions,
            String executionId, AgentContext ctx,
            Set<String> branchTargets) {

        // 判断当前节点是否为分支跳转目标（防止顺序穿透）
        boolean isBranchTarget = branchTargets.contains(node.id());

        return switch (node.type()) {
            // ===== TOOL 节点：调用插件执行 =====
            case TOOL -> nodeExecutor.executeToolNode(node, contextData, executionId, ctx)
                    .thenCompose(result -> {
                        // 将插件执行结果存入 contextData，供后续节点通过 ${nodes.<id>.result.xxx} 引用
                        putNodeResult(contextData, node.id(), result);
                        recordNodeExecution(executions, node.id(), Status.SUCCESS, result, null);
                        // 分支目标节点执行完后直接返回，不再继续顺序执行
                        if (isBranchTarget) {
                            return CompletableFuture.completedFuture(null);
                        }
                        // 查找并执行下一个顺序节点
                        return findAndExecuteNext(pipeline, node, contextData, executions, executionId, ctx, branchTargets);
                    });

            // ===== CONDITION 节点：条件分支跳转 =====
            case CONDITION -> {
                // 对条件表达式求值（支持 ${} 变量插值 + SpEL 布尔表达式）
                boolean conditionResult = expressionEvaluator.isTrue(node.condition(), contextData);
                // 根据条件结果选择跳转目标
                String nextId = conditionResult ? node.onTrue() : node.onFalse();
                log.debug("Condition node '{}': {} -> {}", node.id(), node.condition(), conditionResult);

                // 条件目标为空则终止当前分支
                if (nextId == null) {
                    yield CompletableFuture.completedFuture(null);
                }
                // 查找目标节点并递归执行
                PipelineNode nextNode = pipeline.findNode(nextId);
                if (nextNode == null) {
                    throw new PipelineException(ErrorCode.PIPELINE_NODE_NOT_FOUND,
                            "Node not found: " + nextId, ctx.traceId());
                }
                yield executeFromNode(pipeline, nextNode, contextData, executions, executionId, ctx, branchTargets);
            }

            // ===== PARALLEL 节点：并行执行多个分支 =====
            case PARALLEL -> parallelAggregator.executeParallel(
                            node, contextData, executions, executionId, ctx, this)
                    .thenCompose(results -> {
                        // 并行结果是一个 Map{branchId -> branchResult}，整体存入 contextData
                        putNodeResult(contextData, node.id(), results);
                        recordNodeExecution(executions, node.id(), Status.SUCCESS, results, null);
                        if (isBranchTarget) {
                            return CompletableFuture.completedFuture(null);
                        }
                        return findAndExecuteNext(pipeline, node, contextData, executions, executionId, ctx, branchTargets);
                    });

            // ===== APPROVAL 节点：等待人工审批 =====
            case APPROVAL -> approvalGate.waitForApproval(node, executionId, ctx)
                    .thenCompose(approved -> {
                        if (!approved) {
                            // 审批被拒绝（手动拒绝或超时自动拒绝）
                            throw new PipelineException(ErrorCode.PIPELINE_APPROVAL_REJECTED,
                                    "Approval rejected: " + node.id(), ctx.traceId());
                        }
                        recordNodeExecution(executions, node.id(), Status.SUCCESS, "approved", null);
                        if (isBranchTarget) {
                            return CompletableFuture.completedFuture(null);
                        }
                        return findAndExecuteNext(pipeline, node, contextData, executions, executionId, ctx, branchTargets);
                    });

            // ===== ERROR 节点：立即终止流水线 =====
            case ERROR -> {
                recordNodeExecution(executions, node.id(), Status.FAILED, null, node.errorMessage());
                throw new PipelineException(ErrorCode.PIPELINE_PARSE_ERROR,
                        node.errorMessage(), ctx.traceId());
            }

            // ===== THINK 节点：调用 LLM 动态决策 =====
            case THINK -> executeThinkNode(node, contextData, executionId, ctx)
                    .thenCompose(thinkResult -> {
                        putNodeResult(contextData, node.id(), thinkResult);
                        recordNodeExecution(executions, node.id(), Status.SUCCESS, thinkResult, null);

                        // 根据 decision 字段选择跳转路径（类似 CONDITION 节点）
                        boolean decision = extractDecision(thinkResult);
                        String nextId = decision ? node.onTrue() : node.onFalse();
                        log.info("THINK node '{}': decision={}, reason={}",
                                node.id(), decision, extractReason(thinkResult));

                        if (nextId == null) {
                            return CompletableFuture.completedFuture(null);
                        }
                        PipelineNode nextNode = pipeline.findNode(nextId);
                        if (nextNode == null) {
                            throw new PipelineException(ErrorCode.PIPELINE_NODE_NOT_FOUND,
                                    "Node not found: " + nextId, ctx.traceId());
                        }
                        return executeFromNode(pipeline, nextNode, contextData, executions, executionId, ctx, branchTargets);
                    });

            // ===== AGENT 节点：委派子任务给其他 Agent =====
            case AGENT -> executeAgentNode(node, contextData, executionId, ctx)
                    .thenCompose(agentResult -> {
                        putNodeResult(contextData, node.id(), agentResult);
                        recordNodeExecution(executions, node.id(), Status.SUCCESS, agentResult, null);
                        if (isBranchTarget) {
                            return CompletableFuture.completedFuture(null);
                        }
                        return findAndExecuteNext(pipeline, node, contextData, executions, executionId, ctx, branchTargets);
                    });
        };
    }

    /**
     * 查找并执行下一个顺序节点。
     * 在流水线节点列表中，当前节点的下一个即为顺序后继。
     * 如果 pipeline 为 null（处于并行分支内），直接返回不再继续。
     */
    private CompletableFuture<Object> findAndExecuteNext(
            Pipeline pipeline, PipelineNode currentNode,
            Map<String, Object> contextData,
            Map<String, NodeExecution> executions,
            String executionId, AgentContext ctx,
            Set<String> branchTargets) {

        // pipeline 为 null 表示当前在并行分支内执行，分支结束后由 ParallelAggregator 统一处理
        if (pipeline == null) {
            return CompletableFuture.completedFuture(null);
        }

        // 在节点列表中查找当前节点的下一个顺序节点
        int currentIndex = pipeline.nodes().indexOf(currentNode);
        if (currentIndex >= 0 && currentIndex < pipeline.nodes().size() - 1) {
            PipelineNode nextNode = pipeline.nodes().get(currentIndex + 1);
            return executeFromNode(pipeline, nextNode, contextData, executions, executionId, ctx, branchTargets);
        }
        return CompletableFuture.completedFuture(null);
    }

    /**
     * 将节点执行结果存入上下文数据总线。
     * 存储路径: contextData["nodes"][nodeId]["result"] = result
     * 后续节点可通过 ${nodes.<nodeId>.result.fieldName} 引用。
     */
    @SuppressWarnings("unchecked")
    void putNodeResult(Map<String, Object> contextData, String nodeId, Object result) {
        Map<String, Object> nodes = (Map<String, Object>) contextData.get("nodes");
        // 使用 HashMap 而非 Map.of，因为插件可能返回 null
        Map<String, Object> nodeResult = new HashMap<>();
        nodeResult.put("result", result);
        nodes.put(nodeId, nodeResult);
    }

    /**
     * 记录单个节点的执行结果（状态、输出、耗时等），
     * 最终通过 PipelineResult.nodeExecutions() 返回给调用方。
     */
    private void recordNodeExecution(Map<String, NodeExecution> executions, String nodeId,
                                     Status status, Object result, String errorMessage) {
        long now = System.currentTimeMillis();
        executions.put(nodeId, new NodeExecution(nodeId, status, result, errorMessage, now, now, 0));
    }

    /** 将 ErrorCode 映射为流水线状态（SUCCESS/FAILED/TIMEOUT）。 */
    private Status mapToStatus(ErrorCode code) {
        return switch (code) {
            case PIPELINE_APPROVAL_REJECTED -> Status.FAILED;
            case PIPELINE_TIMEOUT, PLUGIN_TIMEOUT -> Status.TIMEOUT;
            default -> Status.FAILED;
        };
    }

    // ===== THINK 节点专用方法 =====

    /**
     * 执行 THINK 节点：调用 LLM 进行动态决策。
     * <p>
     * 流程：
     * 1. 对 prompt 模板做变量插值（复用 ExpressionEvaluator）
     * 2. 构建 system + user 消息，约束 LLM 输出 JSON 格式
     * 3. 调用 LLM（使用指定模型等级，默认 SMALL）
     * 4. 解析 LLM 返回的 {"decision": true/false, "reason": "..."}
     */
    private CompletableFuture<Map<String, Object>> executeThinkNode(
            PipelineNode node, Map<String, Object> contextData,
            String executionId, AgentContext ctx) {

        // 1. 对 prompt 模板做变量插值
        String resolvedPrompt;
        try {
            Object evaluated = expressionEvaluator.evaluate(node.prompt(), contextData);
            resolvedPrompt = evaluated != null ? evaluated.toString() : "";
        } catch (Exception e) {
            log.warn("THINK node '{}': prompt interpolation failed, using raw prompt. Error: {}",
                    node.id(), e.getMessage());
            resolvedPrompt = node.prompt();
        }

        // 2. 构建 system + user 消息
        String systemPrompt = """
                你是一个流水线决策引擎。请根据提供的上下文信息做出判断。
                严格按 JSON 格式输出：{"decision": true, "reason": "理由"} 或 {"decision": false, "reason": "理由"}
                decision 必须是布尔值 true 或 false，不要使用字符串。
                只输出 JSON，不要输出其他内容。""";

        List<Map<String, String>> messages = List.of(
                Map.of("role", "system", "content", systemPrompt),
                Map.of("role", "user", "content", resolvedPrompt)
        );

        // 3. 确定模型等级（默认 SMALL，低延迟低成本）
        LlmConfig.ModelTier tier = LlmConfig.ModelTier.SMALL;
        if (node.modelTier() != null && !node.modelTier().isBlank()) {
            try {
                tier = LlmConfig.ModelTier.valueOf(node.modelTier().toUpperCase());
            } catch (IllegalArgumentException ignored) {}
        }

        // 4. 调用 LLM 并解析决策结果
        return llmClient.completeAsync(messages, tier)
                .thenApply(response -> parseThinkResponse(response.content()))
                .orTimeout(node.timeout().toMillis(), TimeUnit.MILLISECONDS);
    }

    /**
     * 解析 THINK 节点的 LLM 响应（防御性三级回退）。
     * 1. 直接解析 JSON
     * 2. 剥离 markdown 代码块后重试
     * 3. 全部失败则默认 decision=false
     */
    @SuppressWarnings("unchecked")
    private Map<String, Object> parseThinkResponse(String content) {
        // 回退 1：直接解析
        try {
            return objectMapper.readValue(content, Map.class);
        } catch (Exception ignored) {}

        // 回退 2：剥离 markdown 代码块
        String cleaned = content
                .replaceAll("```json\\s*", "")
                .replaceAll("```\\s*", "")
                .trim();
        try {
            return objectMapper.readValue(cleaned, Map.class);
        } catch (Exception ignored) {}

        // 回退 3：全部失败，默认 decision=false
        log.warn("THINK: failed to parse LLM response as JSON, defaulting to decision=false. Raw: {}",
                content.length() > 200 ? content.substring(0, 200) + "..." : content);
        return Map.of("decision", false, "reason", "LLM response parse failed, defaulting to false");
    }

    /**
     * 从 THINK 结果中提取 decision 布尔值。
     */
    private boolean extractDecision(Object thinkResult) {
        if (thinkResult instanceof Map<?, ?> map) {
            Object decision = map.get("decision");
            if (decision instanceof Boolean b) return b;
            if (decision != null) return Boolean.parseBoolean(decision.toString());
        }
        return false;
    }

    /**
     * 从 THINK 结果中提取 reason 字符串（用于日志记录）。
     */
    private String extractReason(Object thinkResult) {
        if (thinkResult instanceof Map<?, ?> map) {
            Object reason = map.get("reason");
            return reason != null ? reason.toString() : "no reason provided";
        }
        return "no reason provided";
    }

    // ===== AGENT 节点专用方法 =====

    /**
     * 执行 AGENT 节点：将子任务委派给另一个领域 Agent。
     * <p>
     * 流程：
     * 1. 对 agentTask 做变量插值（复用 ExpressionEvaluator）
     * 2. 从 AgentRegistry 查找目标 Agent
     * 3. 构建子 AgentContext（继承 traceId）
     * 4. 调用 agent.handle(agentTask, input, subCtx)
     * 5. 返回 AgentResult.data 作为节点结果
     */
    private CompletableFuture<Object> executeAgentNode(
            PipelineNode node, Map<String, Object> contextData,
            String executionId, AgentContext ctx) {

        // 1. 查找目标 Agent
        DomainAgent targetAgent = agentRegistry != null
                ? agentRegistry.getAgent(node.agentId()) : null;
        if (targetAgent == null) {
            log.error("AGENT node '{}': agent '{}' not found", node.id(), node.agentId());
            return CompletableFuture.failedFuture(
                    new PipelineException(ErrorCode.PIPELINE_NODE_NOT_FOUND,
                            "Agent not found: " + node.agentId(), ctx.traceId()));
        }

        // 2. 对 agentTask 做变量插值
        String resolvedTask;
        try {
            Object evaluated = expressionEvaluator.evaluate(node.agentTask(), contextData);
            resolvedTask = evaluated != null ? evaluated.toString() : node.agentTask();
        } catch (Exception e) {
            log.warn("AGENT node '{}': task interpolation failed, using raw task. Error: {}",
                    node.id(), e.getMessage());
            resolvedTask = node.agentTask();
        }

        // 3. 构建子 AgentContext（继承 traceId，新 sessionId 避免冲突）
        AgentContext subCtx = new AgentContext(
                ctx.traceId(),
                ctx.sessionId() + "-agent-" + node.id(),
                node.agentId(),
                ctx.user()
        );

        log.info("AGENT node '{}': delegating to agent='{}', task='{}'",
                node.id(), node.agentId(),
                resolvedTask.length() > 100 ? resolvedTask.substring(0, 100) + "..." : resolvedTask);

        // 4. 调用目标 Agent 并提取结果
        return targetAgent.handle(resolvedTask, Map.of(), subCtx)
                .thenApply(agentResult -> {
                    log.info("AGENT node '{}': agent '{}' returned success={}",
                            node.id(), node.agentId(), agentResult.success());
                    return agentResult.data() != null ? agentResult.data() : agentResult.response();
                })
                .orTimeout(node.timeout().toMillis(), TimeUnit.MILLISECONDS);
    }
}
