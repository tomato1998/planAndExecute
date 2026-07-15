package com.smartemployee.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartemployee.config.LlmConfig;
import com.smartemployee.llm.LlmClient;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 多智能体调度 Supervisor（顶层路由 Agent）。
 * <p>
 * 负责接收用户的复杂请求，通过 LLM 拆解为多个子任务，分别派发给对应的领域 Agent 执行，
 * 最终汇总所有子 Agent 的结果返回给用户。
 * <p>
 * 核心能力：
 * <ul>
 *   <li><b>LLM 任务拆解</b>：将用户请求发给大模型，生成结构化的 TaskPlan</li>
 *   <li><b>串行调度</b>：按顺序执行子任务，前一个结果可注入后一个的 input</li>
 *   <li><b>并行调度</b>：多个 parallel=true 的子任务并发执行</li>
 *   <li><b>结果合并</b>：支持 concat / map / llm_summary 三种合并策略</li>
 *   <li><b>防御性解析</b>：LLM 输出的任务计划 JSON 解析失败时，三级回退处理</li>
 * </ul>
 * <p>
 * 执行流程：
 * <pre>
 * 用户请求 → planTasks(LLM 拆解) → executePlan
 *     ├── 串行子任务 → thenCompose 链式执行
 *     └── 并行子任务 → CompletableFuture.allOf 并发
 *           ↓
 *     mergeResults(合并策略) → AgentResult
 * </pre>
 */
@Component
public class SupervisorAgent {

    private static final Logger log = LoggerFactory.getLogger(SupervisorAgent.class);

    private final LlmClient llmClient;
    private final AgentRegistry agentRegistry;
    private final ObjectMapper objectMapper;

    public SupervisorAgent(LlmClient llmClient, AgentRegistry agentRegistry, ObjectMapper objectMapper) {
        this.llmClient = llmClient;
        this.agentRegistry = agentRegistry;
        this.objectMapper = objectMapper;
    }

    /**
     * 调度入口：接收用户请求，LLM 拆解后分发给子 Agent 执行。
     *
     * @param userMessage 用户原始消息
     * @param input       结构化输入参数
     * @param ctx         执行上下文
     * @return 异步执行结果（合并所有子 Agent 的输出）
     */
    public CompletableFuture<AgentResult> dispatch(
            String userMessage, Map<String, Object> input, AgentContext ctx) {

        long startTime = System.currentTimeMillis();
        log.info("Supervisor dispatching: message='{}', input={}", userMessage, input);

        return planTasks(userMessage, input, ctx)
                .thenCompose(plan -> {
                    log.info("Supervisor plan: summary='{}', subTasks={}, mergeStrategy={}",
                            plan.summary(), plan.subTasks().size(), plan.mergeStrategy());
                    return executePlan(plan, ctx);
                })
                .thenApply(result -> {
                    long duration = System.currentTimeMillis() - startTime;
                    log.info("Supervisor dispatch completed in {}ms", duration);
                    return result;
                })
                .exceptionally(ex -> {
                    long duration = System.currentTimeMillis() - startTime;
                    log.error("Supervisor dispatch failed: {}", ex.getMessage());
                    return AgentResult.failure("Supervisor error: " + ex.getMessage(), duration);
                });
    }

    // ===== 任务拆解 =====

    /**
     * 通过 LLM 将用户请求拆解为结构化的 TaskPlan。
     */
    private CompletableFuture<TaskPlan> planTasks(
            String userMessage, Map<String, Object> input, AgentContext ctx) {

        String prompt = buildPlanningPrompt(userMessage, input);

        return llmClient.completeAsync(prompt, LlmConfig.ModelTier.MEDIUM)
                .thenApply(response -> parsePlanResponse(response.content()));
    }

    /**
     * 构建任务拆解 prompt。
     * 包含所有可用 Agent 的 capabilities 列表和输出格式约束。
     */
    private String buildPlanningPrompt(String userMessage, Map<String, Object> input) {
        StringBuilder sb = new StringBuilder();
        sb.append("You are a task supervisor. Decompose the user request into sub-tasks for available agents.\n\n");

        // 列出所有可用 Agent
        sb.append("Available agents:\n");
        for (DomainAgent agent : agentRegistry.listAgents()) {
            sb.append("- ").append(agent.getId()).append(": ").append(agent.getName());
            sb.append(" (capabilities: ");
            for (Capability cap : agent.getCapabilities()) {
                sb.append(cap.name()).append(", ");
            }
            sb.setLength(sb.length() - 2); // 去掉末尾逗号
            sb.append(")\n");
        }

        sb.append("\nUser request: ").append(userMessage).append("\n");
        if (input != null && !input.isEmpty()) {
            sb.append("Input parameters: ").append(input).append("\n");
        }

        sb.append("\nOutput JSON format (only output JSON, no other content):\n");
        sb.append("{\n");
        sb.append("  \"summary\": \"brief task summary\",\n");
        sb.append("  \"subTasks\": [\n");
        sb.append("    {\"agentId\": \"agent-id\", \"task\": \"task description\", \"input\": {}, \"parallel\": false}\n");
        sb.append("  ],\n");
        sb.append("  \"mergeStrategy\": \"concat\"\n");
        sb.append("}\n");
        sb.append("\nmergeStrategy options: \"concat\" (simple string concat), \"map\" (keyed by agentId), \"llm_summary\" (AI summary)\n");
        sb.append("Set parallel=true for sub-tasks that can run concurrently.\n");

        return sb.toString();
    }

    /**
     * 解析 LLM 返回的任务计划 JSON（防御性三级回退）。
     */
    @SuppressWarnings("unchecked")
    private TaskPlan parsePlanResponse(String content) {
        // 回退 1：直接解析
        try {
            Map<String, Object> json = objectMapper.readValue(content, Map.class);
            return mapToTaskPlan(json);
        } catch (Exception ignored) {}

        // 回退 2：剥离 markdown 代码块
        String cleaned = content
                .replaceAll("```json\\s*", "")
                .replaceAll("```\\s*", "")
                .trim();
        try {
            Map<String, Object> json = objectMapper.readValue(cleaned, Map.class);
            return mapToTaskPlan(json);
        } catch (Exception ignored) {}

        // 回退 3：全部失败，返回单任务（交给第一个可用 Agent）
        log.warn("Supervisor: failed to parse LLM plan response, falling back to single-agent. Raw: {}",
                content.length() > 200 ? content.substring(0, 200) + "..." : content);

        DomainAgent firstAgent = agentRegistry.listAgents().isEmpty()
                ? null : agentRegistry.listAgents().get(0);
        String fallbackAgentId = firstAgent != null ? firstAgent.getId() : "unknown";

        return new TaskPlan(
                "Fallback: single agent dispatch",
                List.of(new SubTask(fallbackAgentId, content, Map.of(), false)),
                "concat"
        );
    }

    @SuppressWarnings("unchecked")
    private TaskPlan mapToTaskPlan(Map<String, Object> json) {
        String summary = json.getOrDefault("summary", "").toString();
        String mergeStrategy = json.getOrDefault("mergeStrategy", "concat").toString();

        List<SubTask> subTasks = new ArrayList<>();
        Object subTasksObj = json.get("subTasks");
        if (subTasksObj instanceof List<?> list) {
            for (Object item : list) {
                if (item instanceof Map<?, ?> rawMap) {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> map = (Map<String, Object>) rawMap;
                    String agentId = map.getOrDefault("agentId", "").toString();
                    String task = map.getOrDefault("task", "").toString();
                    Map<String, Object> input = map.get("input") instanceof Map<?, ?> m
                            ? (Map<String, Object>) m : Map.of();
                    boolean parallel = Boolean.TRUE.equals(map.get("parallel"))
                            || "true".equals(String.valueOf(map.get("parallel")));
                    subTasks.add(new SubTask(agentId, task, input, parallel));
                }
            }
        }

        return new TaskPlan(summary, subTasks, mergeStrategy);
    }

    // ===== 任务执行 =====

    /**
     * 执行任务计划：按串行/并行分组调度子 Agent。
     * <p>
     * 执行策略：
     * - parallel=false 的子任务按顺序串行执行（前一个结果可注入后一个 input）
     * - parallel=true 的连续子任务批量并发执行
     */
    private CompletableFuture<AgentResult> executePlan(TaskPlan plan, AgentContext ctx) {
        if (plan.subTasks().isEmpty()) {
            return CompletableFuture.completedFuture(
                    AgentResult.success("No sub-tasks generated.", null, 0));
        }

        long startTime = System.currentTimeMillis();
        Map<String, Object> results = new ConcurrentHashMap<>();

        // 按 parallel 字段分组执行
        return executeSubTasksSequential(plan.subTasks(), results, ctx)
                .thenApply(v -> {
                    long duration = System.currentTimeMillis() - startTime;
                    return mergeResults(plan, results, duration, ctx);
                });
    }

    /**
     * 按顺序执行子任务列表。
     * 连续的 parallel=true 任务批量并发，parallel=false 的任务串行等待。
     */
    private CompletableFuture<Void> executeSubTasksSequential(
            List<SubTask> subTasks, Map<String, Object> results, AgentContext ctx) {

        CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);

        int i = 0;
        while (i < subTasks.size()) {
            SubTask current = subTasks.get(i);

            if (current.parallel()) {
                // 收集连续的 parallel=true 任务，批量并发
                List<SubTask> parallelBatch = new ArrayList<>();
                while (i < subTasks.size() && subTasks.get(i).parallel()) {
                    parallelBatch.add(subTasks.get(i));
                    i++;
                }
                final List<SubTask> batch = parallelBatch;
                chain = chain.thenCompose(v -> executeParallelBatch(batch, results, ctx));
            } else {
                // 串行执行单个任务
                final SubTask task = current;
                final int taskIndex = i;
                chain = chain.thenCompose(v -> executeSingleSubTask(task, results, ctx, taskIndex));
                i++;
            }
        }

        return chain;
    }

    /**
     * 并发执行一批子任务。
     */
    private CompletableFuture<Void> executeParallelBatch(
            List<SubTask> batch, Map<String, Object> results, AgentContext ctx) {

        log.info("Supervisor: executing {} parallel sub-tasks", batch.size());

        List<CompletableFuture<Void>> futures = batch.stream()
                .map(task -> executeSingleSubTask(task, results, ctx, batch.indexOf(task)))
                .toList();

        return CompletableFuture.allOf(futures.toArray(new CompletableFuture[0]));
    }

    /**
     * 执行单个子任务：查找目标 Agent 并调用 handle()。
     */
    private CompletableFuture<Void> executeSingleSubTask(
            SubTask subTask, Map<String, Object> results, AgentContext ctx, int taskIndex) {

        DomainAgent agent = agentRegistry.getAgent(subTask.agentId());
        if (agent == null) {
            log.warn("Supervisor: agent '{}' not found, skipping sub-task", subTask.agentId());
            results.put(subTask.agentId(), Map.of("error", "Agent not found: " + subTask.agentId()));
            return CompletableFuture.completedFuture(null);
        }

        // 构建子 AgentContext（继承 traceId，使用子任务专属 sessionId）
        AgentContext subCtx = new AgentContext(
                ctx.traceId(),
                ctx.sessionId() + "-sub" + taskIndex,
                subTask.agentId(),
                ctx.user()
        );

        log.info("Supervisor: dispatching to agent='{}', task='{}'", subTask.agentId(), subTask.task());

        return agent.handle(subTask.task(), subTask.input(), subCtx)
                .thenAccept(result -> {
                    results.put(subTask.agentId(), result);
                    log.info("Supervisor: agent '{}' completed, success={}", subTask.agentId(), result.success());
                })
                .exceptionally(ex -> {
                    log.error("Supervisor: agent '{}' failed: {}", subTask.agentId(), ex.getMessage());
                    results.put(subTask.agentId(),
                            AgentResult.failure("Agent error: " + ex.getMessage(), 0));
                    return null;
                });
    }

    // ===== 结果合并 =====

    /**
     * 按合并策略汇总所有子 Agent 的执行结果。
     */
    private AgentResult mergeResults(TaskPlan plan, Map<String, Object> results,
                                      long duration, AgentContext ctx) {

        String strategy = plan.mergeStrategy() != null ? plan.mergeStrategy() : "concat";

        return switch (strategy) {
            case "map" -> {
                // 按 agentId 索引：Map{agentId -> AgentResult}
                yield AgentResult.success(plan.summary(), results, duration);
            }
            case "llm_summary" -> {
                // 调用 LLM 做智能摘要（异步）
                yield llmSummaryMerge(plan, results, duration, ctx).join();
            }
            default -> {
                // "concat"：将所有结果拼接为字符串
                StringBuilder sb = new StringBuilder();
                sb.append("Task: ").append(plan.summary()).append("\n\n");
                for (var entry : results.entrySet()) {
                    sb.append("[").append(entry.getKey()).append("]: ");
                    Object val = entry.getValue();
                    if (val instanceof AgentResult ar) {
                        sb.append(ar.success() ? "SUCCESS" : "FAILED");
                        sb.append(" - ").append(ar.response());
                    } else {
                        sb.append(val);
                    }
                    sb.append("\n");
                }
                yield AgentResult.success(sb.toString(), results, duration);
            }
        };
    }

    /**
     * LLM 智能摘要合并：将所有子 Agent 结果交给 LLM 生成统一的总结报告。
     */
    private CompletableFuture<AgentResult> llmSummaryMerge(
            TaskPlan plan, Map<String, Object> results, long duration, AgentContext ctx) {

        StringBuilder sb = new StringBuilder();
        sb.append("Please summarize the following multi-agent execution results into a concise report.\n\n");
        sb.append("Original task: ").append(plan.summary()).append("\n\n");
        sb.append("Agent results:\n");
        for (var entry : results.entrySet()) {
            sb.append("- ").append(entry.getKey()).append(": ");
            Object val = entry.getValue();
            if (val instanceof AgentResult ar) {
                sb.append(ar.response());
                if (ar.data() != null) {
                    sb.append(" | Data: ").append(ar.data());
                }
            } else {
                sb.append(val);
            }
            sb.append("\n");
        }

        return llmClient.completeAsync(sb.toString(), LlmConfig.ModelTier.SMALL)
                .thenApply(response -> AgentResult.success(response.content(), results, duration))
                .exceptionally(ex -> AgentResult.success(
                        "LLM summary failed, raw results available in data.", results, duration));
    }
}
