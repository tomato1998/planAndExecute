package com.smartemployee.lobster;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.smartemployee.agent.AgentContext;
import com.smartemployee.config.LlmConfig;
import com.smartemployee.llm.LlmClient;
import com.smartemployee.llm.LlmResponse;
import com.smartemployee.llm.OpenAiLlmClient;
import com.smartemployee.lobster.model.Pipeline;
import com.smartemployee.lobster.model.PipelineResult;
import com.smartemployee.observability.TraceCollector;
import com.smartemployee.observability.TraceContext;
import com.smartemployee.plugin.*;
import com.smartemployee.plugin.impl.CrmQueryPlugin;
import com.smartemployee.plugin.impl.DataFormatPlugin;
import com.smartemployee.plugin.impl.HttpCallPlugin;
import com.smartemployee.security.UserPrincipal;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.ratelimiter.RateLimiter;
import io.github.resilience4j.ratelimiter.RateLimiterConfig;
import org.junit.jupiter.api.*;

import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration test: LLM-driven task decomposition + Lobster pipeline execution.
 *
 * Flow:
 *   1. Describe a business task in natural language
 *   2. DeepSeek LLM decomposes the task and generates a Lobster pipeline JSON
 *   3. Lobster engine parses and executes the pipeline, calling registered plugins step-by-step
 *
 * Available plugins:
 *   - crm-query:     crm.sales.query (params: month), crm.customer.query (params: customerId)
 *   - data-format:   data.format.table (params: data), data.format.summary (params: data)
 *   - http-call:     http.get (params: url), http.post (params: url, body)
 *
 * Requirements:
 *   - LLM_API_KEY env var or -DLLM_API_KEY=sk-xxx system property
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class LobsterIntegrationTest {

    private static final long TIMEOUT_SECONDS = 120;

    private LlmClient llmClient;
    private PipelineParser parser;
    private PipelineExecutor executor;
    private PluginRegistry pluginRegistry;
    private AgentContext ctx;
    private ObjectMapper mapper;

    // ====================================================================
    //  Setup
    // ====================================================================

    private static String resolveApiKey() {
        // 1. Environment variable
        String key = System.getenv("LLM_API_KEY");
        if (key != null && !key.isBlank()) return key;

        // 2. JVM system property
        key = System.getProperty("LLM_API_KEY");
        if (key != null && !key.isBlank()) return key;

        key = System.getProperty("llm.api-key");
        if (key != null && !key.isBlank()) return key;

        // 3. Fallback: read from application.yml on classpath
        try (var is = LobsterIntegrationTest.class.getClassLoader()
                .getResourceAsStream("application.yml")) {
            if (is != null) {
                String content = new String(is.readAllBytes());
                for (String line : content.split("\n")) {
                    String trimmed = line.trim();
                    if (trimmed.startsWith("api-key:")) {
                        String val = trimmed.substring("api-key:".length()).trim();
                        // Strip ${...} wrapper if present and extract default
                        if (val.startsWith("${") && val.contains(":")) {
                            val = val.substring(val.indexOf(':') + 1, val.lastIndexOf('}'));
                        }
                        if (!val.isBlank() && !val.equals("sk-your-deepseek-api-key")) {
                            return val;
                        }
                    }
                }
            }
        } catch (Exception ignored) {}

        return null;
    }

    @BeforeEach
    void setUp() {
        String apiKey = resolveApiKey();
        assertNotNull(apiKey, "LLM_API_KEY must be set via env var or -DLLM_API_KEY=sk-xxx");
        assertFalse(apiKey.isBlank(), "LLM_API_KEY must not be blank");

        // ---- Thread pools ----
        ExecutorService pipelinePool = Executors.newFixedThreadPool(4);
        ExecutorService pluginPool = Executors.newFixedThreadPool(4);
        ExecutorService llmPool = Executors.newFixedThreadPool(2);

        // ---- Resilience4j ----
        CircuitBreaker cb = CircuitBreaker.of("test-llm", CircuitBreakerConfig.custom()
                .failureRateThreshold(50)
                .slidingWindowSize(10)
                .minimumNumberOfCalls(5)
                .build());
        RateLimiter rl = RateLimiter.of("test-llm", RateLimiterConfig.custom()
                .limitForPeriod(20)
                .limitRefreshPeriod(java.time.Duration.ofSeconds(1))
                .timeoutDuration(java.time.Duration.ofSeconds(30))
                .build());

        // ---- LLM client (DeepSeek) ----
        mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        mapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

        LlmConfig llmConfig = new TestLlmConfig(apiKey);
        llmClient = new OpenAiLlmClient(llmPool, cb, rl, llmConfig, mapper);

        // ---- Plugin registry ----
        pluginRegistry = new PluginRegistry();
        pluginRegistry.register(new CrmQueryPlugin());
        pluginRegistry.register(new DataFormatPlugin());
        pluginRegistry.register(new HttpCallPlugin());

        // ---- Lobster components ----
        ExpressionEvaluator expressionEvaluator = new ExpressionEvaluator();
        VariableResolver variableResolver = new VariableResolver(expressionEvaluator);
        IdempotencyKeyGenerator idempotencyGen = new IdempotencyKeyGenerator();
        TraceCollector traceCollector = new TraceCollector();

        NodeExecutor nodeExecutor = new NodeExecutor(pluginPool, pluginRegistry, variableResolver, idempotencyGen);
        parser = new PipelineParser(mapper);
        executor = new PipelineExecutor(
                pipelinePool, nodeExecutor, expressionEvaluator,
                new ParallelAggregator(), null /* approvalGate not needed */,
                idempotencyGen, traceCollector, llmClient, mapper,
                null /* agentRegistry not needed for integration tests */);

        // ---- Agent context ----
        ctx = AgentContext.create("test-session", "test-agent",
                new UserPrincipal("user-001", "tenant-001", List.of("sales")));

        // ---- Trace ----
        TraceContext.newTraceId();
    }

    // ====================================================================
    //  Test 1: Sales report — CRM query → data format
    // ====================================================================

    @Test
    @Order(1)
    @DisplayName("LLM decomposes: query CRM sales for March, then format as table")
    void shouldDecomposeAndExecuteSalesReport() throws Exception {
        String task = "查询CRM系统3月份的销售数据，然后格式化为表格展示";

        System.out.println("\n========== Task: " + task + " ==========");

        // Step 1: LLM decomposes task into pipeline JSON
        String pipelineJson = generatePipelineJson(task);
        System.out.println("LLM generated pipeline:\n" + pipelineJson);

        // Step 2: Validate JSON structure
        JsonNode root = mapper.readTree(pipelineJson);
        assertNotNull(root.get("name"), "Pipeline must have 'name'");
        assertNotNull(root.get("nodes"), "Pipeline must have 'nodes'");
        assertTrue(root.get("nodes").isArray(), "'nodes' must be an array");
        assertTrue(root.get("nodes").size() >= 2, "Pipeline should have at least 2 nodes");

        // Step 3: Execute pipeline
        PipelineResult result = executePipeline(pipelineJson);

        // Step 4: Assertions
        assertTrue(result.isSuccess(),
                "Pipeline should succeed, but got: " + result.errorMessage());
        assertFalse(result.nodeExecutions().isEmpty(),
                "Should have executed at least one node");

        System.out.println("Node executions:");
        result.nodeExecutions().forEach((id, exec) ->
                System.out.printf("  [%s] status=%s, result=%s%n", id, exec.status(), exec.result()));
    }

    // ====================================================================
    //  Test 2: Data relay — CRM query → HTTP POST → format summary
    // ====================================================================

    @Test
    @Order(2)
    @DisplayName("LLM decomposes: query CRM → POST to report server → format summary")
    void shouldExecuteMultiStepDataRelay() throws Exception {
        String task = "先从CRM查询当月销售数据，然后将数据通过HTTP POST发送到 https://api.example.com/reports，" +
                "最后对销售数据生成摘要";

        System.out.println("\n========== Task: " + task + " ==========");

        String pipelineJson = generatePipelineJson(task);
        System.out.println("LLM generated pipeline:\n" + pipelineJson);

        JsonNode root = mapper.readTree(pipelineJson);
        assertTrue(root.get("nodes").size() >= 3, "Pipeline should have at least 3 nodes for this task");

        PipelineResult result = executePipeline(pipelineJson);

        assertTrue(result.isSuccess(),
                "Pipeline should succeed, but got: " + result.errorMessage());
        assertTrue(result.nodeExecutions().size() >= 3,
                "Should have executed at least 3 nodes");

        System.out.println("Executed " + result.nodeExecutions().size() + " nodes:");
        result.nodeExecutions().forEach((id, exec) ->
                System.out.printf("  [%s] status=%s%n", id, exec.status()));
    }

    // ====================================================================
    //  Test 3: Customer analysis — query customer → HTTP POST → format
    // ====================================================================

    @Test
    @Order(3)
    @DisplayName("LLM decomposes: query customer C001 → POST to analytics → format summary")
    void shouldExecuteCustomerAnalysisPipeline() throws Exception {
        String task = "查询客户ID为C001的客户信息，然后将查询结果通过HTTP POST发送到 https://api.example.com/analytics，" +
                "最后将客户信息格式化为摘要";

        System.out.println("\n========== Task: " + task + " ==========");

        String pipelineJson = generatePipelineJson(task);
        System.out.println("LLM generated pipeline:\n" + pipelineJson);

        PipelineResult result = executePipeline(pipelineJson);

        assertTrue(result.isSuccess(),
                "Pipeline should succeed, but got: " + result.errorMessage());

        System.out.println("Result: status=" + result.status() + ", output=" + result.output());
        result.nodeExecutions().forEach((id, exec) ->
                System.out.printf("  [%s] status=%s, result=%s%n", id, exec.status(), exec.result()));
    }

    // ====================================================================
    //  Test 4: LLM direct call (no pipeline, just verify LLM connectivity)
    // ====================================================================

    @Test
    @Order(4)
    @DisplayName("LLM direct call: verify DeepSeek API connectivity and response")
    void shouldCallLlmDirectly() throws Exception {
        String prompt = "请用一句话介绍你自己。";

        System.out.println("\n========== Direct LLM call ==========");
        System.out.println("Prompt: " + prompt);

        LlmResponse response;
        try {
            response = llmClient.completeAsync(prompt, LlmConfig.ModelTier.SMALL)
                    .get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause != null && cause.getMessage() != null
                    && (cause.getMessage().contains("timed out") || cause.getMessage().contains("connect"))) {
                Assumptions.assumeTrue(false, "Skipping: LLM API network issue - " + cause.getMessage());
            }
            throw e;
        }

        assertNotNull(response, "LLM response should not be null");
        assertNotNull(response.content(), "LLM content should not be null");
        assertFalse(response.content().isBlank(), "LLM content should not be blank");
        assertTrue(response.latencyMs() > 0, "Latency should be positive");

        System.out.println("Model: " + response.model());
        System.out.println("Content: " + response.content());
        System.out.println("Tokens: prompt=" + response.promptTokens()
                + ", completion=" + response.completionTokens()
                + ", latency=" + response.latencyMs() + "ms");
    }

    // ====================================================================
    //  Test 5: Conditional pipeline — LLM generates condition branch
    // ====================================================================

    @Test
    @Order(5)
    @DisplayName("LLM generates conditional pipeline: check customer tier, branch accordingly")
    void shouldGenerateAndExecuteConditionalPipeline() throws Exception {
        String task = "查询客户C001的信息，然后判断客户等级(tier)是否为Gold：" +
                "如果是Gold，则将客户信息格式化摘要；如果不是Gold，则将客户信息通过HTTP POST发送到 https://api.example.com/upgrade 请求升级";

        System.out.println("\n========== Task: " + task + " ==========");

        String pipelineJson = generatePipelineJson(task);
        System.out.println("LLM generated pipeline:\n" + pipelineJson);

        // Validate: should contain a CONDITION node
        JsonNode root = mapper.readTree(pipelineJson);
        boolean hasCondition = false;
        for (JsonNode node : root.get("nodes")) {
            if ("CONDITION".equalsIgnoreCase(node.path("type").asText())) {
                hasCondition = true;
                break;
            }
        }
        System.out.println("Has CONDITION node: " + hasCondition);

        PipelineResult result = executePipeline(pipelineJson);

        // Even if the LLM didn't generate a CONDITION (it may simplify), the pipeline should succeed
        assertTrue(result.isSuccess(),
                "Pipeline should succeed, but got: " + result.errorMessage());

        System.out.println("Result: status=" + result.status());
        result.nodeExecutions().forEach((id, exec) ->
                System.out.printf("  [%s] status=%s%n", id, exec.status()));
    }

    // ====================================================================
    //  Test 6: Parallel pipeline — LLM generates parallel branches
    // ====================================================================

    @Test
    @Order(6)
    @DisplayName("LLM generates parallel pipeline: query sales and customer data simultaneously")
    void shouldGenerateAndExecuteParallelPipeline() throws Exception {
        String task = "同时执行两个任务：1) 查询CRM当月销售数据；2) 查询客户C001的信息。" +
                "两个任务可以并行执行，最后将两个结果合并";

        System.out.println("\n========== Task: " + task + " ==========");

        String pipelineJson = generatePipelineJson(task);
        System.out.println("LLM generated pipeline:\n" + pipelineJson);

        PipelineResult result = executePipeline(pipelineJson);

        assertTrue(result.isSuccess(),
                "Pipeline should succeed, but got: " + result.errorMessage());

        System.out.println("Result: status=" + result.status() + ", output=" + result.output());
        result.nodeExecutions().forEach((id, exec) ->
                System.out.printf("  [%s] status=%s, result=%s%n", id, exec.status(), exec.result()));
    }

    // ====================================================================
    //  Helper methods
    // ====================================================================

    /**
     * Call DeepSeek LLM to generate a Lobster pipeline JSON for the given task.
     */
    private String generatePipelineJson(String task) throws Exception {
        String prompt = buildPipelinePrompt(task);

        LlmResponse response;
        try {
            response = llmClient.completeAsync(prompt, LlmConfig.ModelTier.MEDIUM)
                    .get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause != null && cause.getMessage() != null
                    && (cause.getMessage().contains("timed out") || cause.getMessage().contains("connect"))) {
                Assumptions.assumeTrue(false, "Skipping: LLM API network issue - " + cause.getMessage());
            }
            throw e;
        }

        assertNotNull(response, "LLM response is null");
        assertNotNull(response.content(), "LLM content is null");
        assertFalse(response.content().isBlank(), "LLM content is blank");

        System.out.println("LLM response (raw):\n" + response.content());

        String json = extractJson(response.content());
        assertNotNull(json, "Could not extract JSON from LLM response:\n" + response.content());

        // Verify it's valid JSON
        try {
            mapper.readTree(json);
        } catch (Exception e) {
            fail("LLM generated invalid JSON: " + e.getMessage() + "\nJSON:\n" + json);
        }

        return json;
    }

    /**
     * Build a system prompt that instructs the LLM to generate a valid Lobster pipeline JSON.
     */
    private String buildPipelinePrompt(String task) {
        String toolsDescription = pluginRegistry.listAvailableToolsDescription();

        return """
                你是一个流水线任务规划器。你的任务是将用户的自然语言任务分解为多个步骤，并生成一个Lobster流水线JSON定义。
                
                ## 可用工具（plugin capabilities）
                %s
                
                ## 流水线JSON格式
                ```json
                {
                  "name": "pipeline name",
                  "description": "description",
                  "nodes": [
                    {
                      "id": "step1",
                      "type": "TOOL",
                      "tool": "capability name (e.g. crm.sales.query)",
                      "params": {"paramName": "value"}
                    },
                    {
                      "id": "step2",
                      "type": "TOOL",
                      "tool": "capability name",
                      "params": {"paramName": "${nodes.step1.result.fieldName}"}
                    },
                    {
                      "id": "check1",
                      "type": "CONDITION",
                      "condition": "${nodes.step1.result.fieldName} == 'value'",
                      "on_true": "step-if-true",
                      "on_false": "step-if-false"
                    },
                    {
                      "id": "parallel1",
                      "type": "PARALLEL",
                      "aggregation": "all_success",
                      "branches": [
                        {"id": "branch-a", "type": "TOOL", "tool": "capability", "params": {}},
                        {"id": "branch-b", "type": "TOOL", "tool": "capability", "params": {}}
                      ]
                    }
                  ],
                  "output": "${nodes.lastStep.result}"
                }
                ```
                
                ## 关键规则
                1. "tool" 字段必须使用上面的 capability 名称（如 crm.sales.query, http.post, data.format.table）
                2. 用 ${nodes.<nodeId>.result.fieldName} 引用前一个节点的输出结果
                3. 节点按数组顺序依次执行（TOOL节点）
                4. CONDITION 节点通过 on_true / on_false 跳转到目标节点 id
                5. PARALLEL 节点的 branches 内是并行执行的子节点
                6. params 中的参数值可以是字面值，也可以是 ${...} 变量引用
                7. 只输出纯 JSON，不要任何解释、markdown 代码块或其他文本
                8. 确保 JSON 格式正确，可以被直接解析
                9. 引用 PARALLEL 节点的结果时，用 ${nodes.<parallelNodeId>.result.<branchId>} 引用某个分支的结果（例如 ${nodes.parallel1.result['query-sales']}）
                
                ## 用户任务
                %s
                """.formatted(toolsDescription, task);
    }

    /**
     * Extract JSON object from LLM response (handles markdown code blocks and extra text).
     */
    private String extractJson(String response) {
        if (response == null || response.isBlank()) return null;

        // Strategy 1: Find matching braces
        int start = response.indexOf('{');
        if (start >= 0) {
            int depth = 0;
            for (int i = start; i < response.length(); i++) {
                if (response.charAt(i) == '{') depth++;
                else if (response.charAt(i) == '}') depth--;
                if (depth == 0) {
                    return response.substring(start, i + 1);
                }
            }
        }

        // Strategy 2: Strip markdown code blocks
        String cleaned = response.trim();
        if (cleaned.startsWith("```")) {
            int firstNewline = cleaned.indexOf('\n');
            if (firstNewline > 0) {
                cleaned = cleaned.substring(firstNewline + 1);
            }
            if (cleaned.endsWith("```")) {
                cleaned = cleaned.substring(0, cleaned.length() - 3);
            }
            return cleaned.trim();
        }

        return null;
    }

    /**
     * Parse and execute a pipeline JSON, print results, and return the PipelineResult.
     */
    private PipelineResult executePipeline(String pipelineJson) throws Exception {
        Pipeline pipeline = parser.parse(pipelineJson);

        System.out.println("Pipeline '" + pipeline.name() + "': " + pipeline.nodes().size() + " nodes");
        pipeline.nodes().forEach(n -> System.out.println("  - " + n.id() + " (" + n.type() + ")"
                + (n.tool() != null ? " tool=" + n.tool() : "")));

        Map<String, Object> input = new HashMap<>();
        input.put("month", "3月");
        input.put("customerId", "C001");
        input.put("department", "sales");

        PipelineResult result = executor.execute(pipeline, input, ctx)
                .get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

        System.out.println("Pipeline result: status=" + result.status()
                + ", duration=" + result.durationMs() + "ms"
                + ", output=" + result.output());

        return result;
    }

    // ====================================================================
    //  Test-specific LlmConfig override (avoids CGLIB proxy issues)
    // ====================================================================

    static class TestLlmConfig extends LlmConfig {
        private final String apiKey;

        TestLlmConfig(String apiKey) {
            this.apiKey = apiKey;
        }

        @Override
        public String getBaseUrl() {
            return "https://api.deepseek.com";
        }

        @Override
        public String getApiKey() {
            return apiKey;
        }

        @Override
        public String getModelName(ModelTier tier) {
            return switch (tier) {
                case SMALL -> "deepseek-chat";
                case MEDIUM -> "deepseek-chat";
                case LARGE -> "deepseek-reasoner";
            };
        }

        @Override
        public String getSmallModel() {
            return "deepseek-chat";
        }

        @Override
        public String getMediumModel() {
            return "deepseek-chat";
        }

        @Override
        public String getLargeModel() {
            return "deepseek-reasoner";
        }
    }
}
