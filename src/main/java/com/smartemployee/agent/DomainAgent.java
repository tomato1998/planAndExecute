package com.smartemployee.agent;

import com.smartemployee.common.exception.BusinessException;
import com.smartemployee.common.exception.ErrorCode;
import com.smartemployee.config.LlmConfig;
import com.smartemployee.llm.LlmClient;
import com.smartemployee.lobster.PipelineExecutor;
import com.smartemployee.lobster.PipelineParser;
import com.smartemployee.lobster.model.Pipeline;
import com.smartemployee.lobster.model.PipelineResult;
import com.smartemployee.memory.DomainMemory;
import com.smartemployee.memory.Experience;
import com.smartemployee.plugin.PluginRegistry;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * 领域 Agent 抽象基类。
 * <p>
 * 每个 Agent 负责一个特定的业务领域（销售、财务、人事等），核心能力：
 * <ul>
 *   <li><b>LLM 驱动流水线生成</b>：将用户自然语言任务交给大模型，生成 Lobster 流水线 JSON</li>
 *   <li><b>错误纠正重试</b>：如果 LLM 生成的 JSON 解析失败，将错误信息反馈给 LLM，重试最多 3 次</li>
 *   <li><b>经验回忆</b>：执行前从 DomainMemory 中检索历史经验，作为 prompt 的上下文参考</li>
 * </ul>
 * <p>
 * 工作流程：
 * 1. 回忆历史经验（类似任务的成功执行方案）
 * 2. 构建 prompt（包含可用工具列表、历史经验、用户任务）
 * 3. 调用 LLM 生成流水线 JSON
 * 4. 解析 JSON → Pipeline 模型
 * 5. 解析失败时反馈错误，重新生成（最多 3 次）
 * 6. 执行流水线
 */
public abstract class DomainAgent {

    private static final Logger log = LoggerFactory.getLogger(DomainAgent.class);
    /** 最大生成重试次数：LLM 生成 JSON 解析失败时的最大重试数 */
    private static final int MAX_GENERATION_ATTEMPTS = 3;

    /** LLM 客户端，用于调用大模型生成流水线 JSON */
    protected final LlmClient llmClient;
    /** 流水线解析器，将 JSON 解析为 Pipeline 模型 */
    protected final PipelineParser pipelineParser;
    /** 流水线执行器，驱动节点链式执行 */
    protected final PipelineExecutor pipelineExecutor;
    /** 插件注册表，用于获取可用工具列表生成 prompt */
    protected final PluginRegistry pluginRegistry;
    /** 领域记忆服务，检索历史经验作为 LLM 上下文 */
    protected final DomainMemory memoryService;

    protected DomainAgent(LlmClient llmClient, PipelineParser pipelineParser,
                          PipelineExecutor pipelineExecutor, PluginRegistry pluginRegistry,
                          DomainMemory memoryService) {
        this.llmClient = llmClient;
        this.pipelineParser = pipelineParser;
        this.pipelineExecutor = pipelineExecutor;
        this.pluginRegistry = pluginRegistry;
        this.memoryService = memoryService;
    }

    /** 获取 Agent 的唯一标识符。 */
    public abstract String getId();

    /** 获取 Agent 的显示名称。 */
    public abstract String getName();

    /** 获取 Agent 负责的业务领域（如 "sales"、"finance"）。 */
    public abstract String getDomain();

    /** 获取 Agent 提供的能力列表。 */
    public abstract List<Capability> getCapabilities();

    /**
     * 处理用户消息并返回执行结果。
     *
     * @param message 用户原始消息文本
     * @param input   解析后的结构化输入参数
     * @param ctx     Agent 执行上下文（含 traceId、sessionId、用户信息）
     * @return 异步 Agent 执行结果
     */
    public abstract CompletableFuture<AgentResult> handle(String message, Map<String, Object> input, AgentContext ctx);

    /**
     * 运行 LLM 生成的流水线，带错误纠正重试机制。
     * <p>
     * 流程：
     * 1. 从领域记忆服务中检索相关历史经验（最多 3 条）
     * 2. 构建 prompt 并调用 LLM 生成流水线 JSON
     * 3. 如果 JSON 解析失败，将错误反馈给 LLM 重新生成（最多 3 次）
     * 4. 解析成功后执行流水线
     *
     * @param taskDescription 用户任务的自然语言描述
     * @param input           结构化输入参数
     * @param ctx             Agent 执行上下文
     * @return 异步流水线执行结果
     */
    protected CompletableFuture<PipelineResult> runGeneratedPipeline(
            String taskDescription, Map<String, Object> input, AgentContext ctx) {

        // 1. 从领域记忆服务中检索相关历史经验（最多 3 条，作为 LLM 的上下文参考）
        List<Experience> experiences = memoryService.recall(getDomain(), taskDescription, 3);

        // 2. 生成流水线（带重试）并执行
        return generatePipelineWithRetry(taskDescription, input, experiences, ctx, 1)
                .thenCompose(pipeline -> pipelineExecutor.execute(pipeline, input, ctx));
    }

    private CompletableFuture<Pipeline> generatePipelineWithRetry(
            String task, Map<String, Object> input,
            List<Experience> experiences, AgentContext ctx, int attempt) {

        return generatePipelineInternal(task, input, experiences, ctx, null, attempt);
    }

    private CompletableFuture<Pipeline> generatePipelineInternal(
            String task, Map<String, Object> input,
            List<Experience> experiences, AgentContext ctx,
            String previousError, int attempt) {

        String prompt = buildPipelinePrompt(task, input, experiences, previousError);

        return llmClient.completeAsync(prompt, LlmConfig.ModelTier.MEDIUM)
                .thenApply(response -> {
                    try {
                        return pipelineParser.parse(response.content());
                    } catch (Exception e) {
                        if (attempt < MAX_GENERATION_ATTEMPTS) {
                            log.warn("Pipeline generation attempt {} failed, retrying: {}",
                                    attempt, e.getMessage());
                            return generatePipelineInternal(
                                    task, input, experiences, ctx,
                                    e.getMessage(), attempt + 1
                            ).join();
                        }
                        throw new BusinessException(ErrorCode.LLM_GENERATION_INVALID,
                                "Pipeline generation failed after " + MAX_GENERATION_ATTEMPTS +
                                        " attempts: " + e.getMessage(),
                                ctx.traceId());
                    }
                });
    }

    /**
     * 构建流水线生成 prompt。
     * prompt 内容包含：
     * - 可用工具列表（从 PluginRegistry 获取）
     * - 历史经验参考
     * - 用户任务和输入参数
     * - 输出格式要求（JSON schema 约束）
     * - 上次生成失败的错误信息（重试时附带）
     */
    private String buildPipelinePrompt(String task, Map<String, Object> input,
                                       List<Experience> experiences, String previousError) {
        StringBuilder sb = new StringBuilder();
        sb.append("You are a Lobster pipeline generator. Generate a pipeline JSON for the user task.\n\n");
        sb.append("Available tools (plugins):\n").append(pluginRegistry.listAvailableToolsDescription()).append("\n");

        if (!experiences.isEmpty()) {
            sb.append("Historical experience reference:\n");
            for (Experience exp : experiences) {
                sb.append("- ").append(exp.approach()).append("\n");
            }
            sb.append("\n");
        }

        sb.append("User task: ").append(task).append("\n");
        sb.append("Input parameters: ").append(input).append("\n\n");

        sb.append("Output requirements:\n");
        sb.append("- Must be valid JSON with name, nodes, output fields\n");
        sb.append("- Node type can only be: tool, condition, parallel, approval, error, think, agent\n");
        sb.append("- Tool nodes must have 'tool' and 'params' fields\n");
        sb.append("- Condition nodes must have 'condition', 'on_true', 'on_false' fields\n");
        sb.append("- Think nodes must have 'prompt', 'on_true', 'on_false' fields (LLM dynamic decision)\n");
        sb.append("- Agent nodes must have 'agent_id' and 'agent_task' fields (delegate to another agent)\n");
        sb.append("- Available agents for agent nodes: sales-agent, finance-agent\n");
        sb.append("- Only output JSON, no markdown code blocks, no other content\n");

        if (previousError != null) {
            sb.append("\nWARNING: Previous generated JSON failed to parse. Error: ");
            sb.append(previousError).append("\n");
            sb.append("Please fix and regenerate.\n");
        }

        return sb.toString();
    }
}
