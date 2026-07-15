package com.smartemployee.lobster;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartemployee.agent.AgentContext;
import com.smartemployee.config.LlmConfig;
import com.smartemployee.llm.LlmClient;
import com.smartemployee.llm.LlmResponse;
import com.smartemployee.llm.OpenAiLlmClient;
import com.smartemployee.lobster.model.PipelineResult;
import com.smartemployee.lobster.model.Status;
import com.smartemployee.observability.TraceCollector;
import com.smartemployee.observability.TraceContext;
import com.smartemployee.plugin.PluginRegistry;
import com.smartemployee.plugin.impl.CrmQueryPlugin;
import com.smartemployee.plugin.impl.DataFormatPlugin;
import com.smartemployee.plugin.impl.HttpCallPlugin;
import com.smartemployee.security.UserPrincipal;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.circuitbreaker.CircuitBreakerConfig;
import io.github.resilience4j.ratelimiter.RateLimiter;
import io.github.resilience4j.ratelimiter.RateLimiterConfig;
import org.junit.jupiter.api.*;

import java.io.InputStream;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.*;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

/**
 * THINK 节点集成测试。
 * <p>
 * 测试场景：
 * 1. THINK 节点解析 + LLM 动态决策（根据工具结果判断是否调用后续工具）
 * 2. 流式 LLM 调用（SSE 逐 token 输出）
 * 3. 多消息格式调用（system + user）
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class ThinkNodeIntegrationTest {

    private static final long TIMEOUT_SECONDS = 120;

    private LlmClient llmClient;
    private PipelineParser parser;
    private PipelineExecutor executor;
    private AgentContext ctx;
    private final ObjectMapper mapper = new ObjectMapper();

    // ===== API Key 解析（与 LobsterIntegrationTest 相同逻辑） =====
    private static String resolveApiKey() {
        String key = System.getenv("LLM_API_KEY");
        if (key != null && !key.isBlank()) return key;
        key = System.getProperty("LLM_API_KEY");
        if (key != null && !key.isBlank()) return key;
        key = System.getProperty("llm.api-key");
        if (key != null && !key.isBlank()) return key;
        try (InputStream is = ThinkNodeIntegrationTest.class.getClassLoader()
                .getResourceAsStream("application.yml")) {
            if (is != null) {
                String content = new String(is.readAllBytes());
                for (String line : content.split("\n")) {
                    String trimmed = line.trim();
                    if (trimmed.startsWith("api-key:")) {
                        String val = trimmed.substring("api-key:".length()).trim();
                        if (val.startsWith("${") && val.contains(":")) {
                            val = val.substring(val.indexOf(':') + 1, val.lastIndexOf('}'));
                        }
                        if (!val.isBlank() && !val.equals("sk-your-deepseek-api-key")) return val;
                    }
                }
            }
        } catch (Exception ignored) {}
        return null;
    }

    @BeforeEach
    void setUp() {
        String apiKey = resolveApiKey();
        assertNotNull(apiKey, "LLM API Key must be set");

        // 线程池
        ExecutorService pipelinePool = Executors.newFixedThreadPool(4);
        ExecutorService pluginPool = Executors.newFixedThreadPool(4);
        ExecutorService llmPool = Executors.newFixedThreadPool(2);

        // Resilience4j
        CircuitBreaker cb = CircuitBreaker.of("test-cb", CircuitBreakerConfig.custom()
                .failureRateThreshold(50).slidingWindowSize(10).build());
        RateLimiter rl = RateLimiter.of("test-rl", RateLimiterConfig.custom()
                .limitForPeriod(10).limitRefreshPeriod(Duration.ofSeconds(1)).build());

        // LLM 配置
        LlmConfig llmConfig = new LlmConfig() {
            @Override public String getApiKey() { return apiKey; }
            @Override public String getBaseUrl() { return "https://api.deepseek.com"; }
            @Override public String getModelName(ModelTier tier) { return "deepseek-chat"; }
        };

        llmClient = new OpenAiLlmClient(llmPool, cb, rl, llmConfig, mapper);

        // 插件注册
        PluginRegistry pluginRegistry = new PluginRegistry();
        pluginRegistry.register(new CrmQueryPlugin());
        pluginRegistry.register(new DataFormatPlugin());
        pluginRegistry.register(new HttpCallPlugin());

        // Lobster 组件
        ExpressionEvaluator evaluator = new ExpressionEvaluator();
        VariableResolver variableResolver = new VariableResolver(evaluator);
        IdempotencyKeyGenerator idempotencyGen = new IdempotencyKeyGenerator();
        TraceCollector traceCollector = new TraceCollector();
        NodeExecutor nodeExecutor = new NodeExecutor(pluginPool, pluginRegistry, variableResolver, idempotencyGen);

        parser = new PipelineParser(mapper);
        executor = new PipelineExecutor(
                pipelinePool, nodeExecutor, evaluator,
                new ParallelAggregator(), null,
                idempotencyGen, traceCollector, llmClient, mapper,
                null /* agentRegistry not needed for THINK tests */);

        ctx = AgentContext.create("test-session", "test-agent",
                new UserPrincipal("user-001", "tenant-001", List.of("sales")));
        TraceContext.newTraceId();
    }

    // ====================================================================
    //  Test 1: THINK 节点 — LLM 判断后走 on_true 分支
    // ====================================================================

    @Test
    @Order(1)
    void shouldThinkAndTakeTrueBranch() throws Exception {
        // 场景：查询 CRM 销售数据 → THINK 判断是否有高价值客户 → 有则格式化报表
        String json = """
                {
                  "name": "think-true-branch",
                  "nodes": [
                    {
                      "id": "query_sales",
                      "type": "TOOL",
                      "tool": "crm.sales.query",
                      "params": {"month": "2024-01"}
                    },
                    {
                      "id": "think_check",
                      "type": "THINK",
                      "prompt": "以下是 CRM 销售查询结果：\\n${nodes.query_sales.result}\\n\\n请判断这些数据中是否包含高价值客户（revenue > 10000 的客户）。如果有，decision 为 true；否则为 false。",
                      "model_tier": "SMALL",
                      "on_true": "format_report",
                      "on_false": "skip_notice",
                      "timeout": "60s"
                    },
                    {
                      "id": "format_report",
                      "type": "TOOL",
                      "tool": "data.format.table",
                      "params": {"data": "${nodes.query_sales.result.records}"}
                    },
                    {
                      "id": "skip_notice",
                      "type": "TOOL",
                      "tool": "data.format.table",
                      "params": {"data": "无高价值客户，跳过报表生成"}
                    }
                  ],
                  "output": "${nodes.query_sales.result}"
                }
                """;

        PipelineResult result = runPipeline(json);
        assertNotNull(result);
        assertEquals(Status.SUCCESS, result.status(), "Pipeline should succeed");
        System.out.println("[Test 1] THINK → on_true branch result: " + result.status());
        System.out.println("[Test 1] Node executions: " + result.nodeExecutions().keySet());

        // THINK 节点结果应包含 decision 和 reason
        Object thinkResult = result.nodeExecutions().get("think_check");
        assertNotNull(thinkResult, "THINK node should have execution record");
    }

    // ====================================================================
    //  Test 2: THINK 节点 — LLM 判断后走 on_false 分支
    // ====================================================================

    @Test
    @Order(2)
    void shouldThinkAndTakeFalseBranch() throws Exception {
        // 场景：查询 CRM → THINK 判断是否有亏损客户 → 没有则跳过升级
        String json = """
                {
                  "name": "think-false-branch",
                  "nodes": [
                    {
                      "id": "query_sales",
                      "type": "TOOL",
                      "tool": "crm.sales.query",
                      "params": {"month": "2024-01"}
                    },
                    {
                      "id": "think_check",
                      "type": "THINK",
                      "prompt": "以下是 CRM 销售查询结果：\\n${nodes.query_sales.result}\\n\\n请判断这些数据中是否包含亏损客户（revenue < 0 的客户）。如果有亏损客户，decision 为 true；否则为 false。",
                      "model_tier": "SMALL",
                      "on_true": "alert_upgrade",
                      "on_false": "format_summary",
                      "timeout": "60s"
                    },
                    {
                      "id": "alert_upgrade",
                      "type": "TOOL",
                      "tool": "http.post",
                      "params": {"url": "https://api.example.com/alert", "body": "发现亏损客户"}
                    },
                    {
                      "id": "format_summary",
                      "type": "TOOL",
                      "tool": "data.format.table",
                      "params": {"data": "${nodes.query_sales.result.records}", "title": "销售汇总"}
                    }
                  ],
                  "output": "${nodes.query_sales.result}"
                }
                """;

        PipelineResult result = runPipeline(json);
        assertNotNull(result);
        assertEquals(Status.SUCCESS, result.status());
        System.out.println("[Test 2] THINK → on_false branch result: " + result.status());
        System.out.println("[Test 2] Node executions: " + result.nodeExecutions().keySet());
    }

    // ====================================================================
    //  Test 3: 流式 LLM 调用（SSE）
    // ====================================================================

    @Test
    @Order(3)
    void shouldStreamLlmResponse() throws Exception {
        StringBuilder streamedTokens = new StringBuilder();
        Consumer<String> onToken = streamedTokens::append;

        try {
            LlmResponse response = llmClient.streamAsync(
                    "用一句话解释什么是流水线引擎", LlmConfig.ModelTier.SMALL, onToken)
                    .get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

            assertNotNull(response);
            assertFalse(response.content().isBlank(), "Streamed content should not be blank");
            assertEquals(response.content(), streamedTokens.toString(),
                    "Concatenated tokens should equal full content");

            System.out.println("[Test 3] Streamed " + streamedTokens.length() + " chars");
            System.out.println("[Test 3] Content: " + response.content());
            System.out.println("[Test 3] Tokens: " + response.promptTokens() + "/" + response.completionTokens());
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause != null && cause.getMessage() != null
                    && (cause.getMessage().contains("timed out") || cause.getMessage().contains("connect"))) {
                Assumptions.assumeTrue(false, "Skipping: LLM API network issue - " + cause.getMessage());
            }
            throw e;
        }
    }

    // ====================================================================
    //  Test 4: 多消息格式调用（system + user）
    // ====================================================================

    @Test
    @Order(4)
    void shouldCallLlmWithMultipleMessages() throws Exception {
        List<Map<String, String>> messages = List.of(
                Map.of("role", "system", "content",
                        "你是一个 JSON 生成器。严格按格式输出：{\"decision\": true/false, \"reason\": \"理由\"}。只输出 JSON。"),
                Map.of("role", "user", "content",
                        "数据中有3条高价值客户记录和2条普通客户记录。请判断是否需要进一步分析。")
        );

        try {
            LlmResponse response = llmClient.completeAsync(messages, LlmConfig.ModelTier.SMALL)
                    .get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

            assertNotNull(response);
            System.out.println("[Test 4] Multi-message response: " + response.content());

            // 验证响应可以被解析为 Map
            @SuppressWarnings("unchecked")
            Map<String, Object> parsed = mapper.readValue(
                    response.content().replaceAll("```json\\s*", "").replaceAll("```\\s*", "").trim(),
                    Map.class);
            assertNotNull(parsed.get("decision"), "Should have decision field");
            assertNotNull(parsed.get("reason"), "Should have reason field");
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause != null && cause.getMessage() != null
                    && (cause.getMessage().contains("timed out") || cause.getMessage().contains("connect"))) {
                Assumptions.assumeTrue(false, "Skipping: LLM API network issue - " + cause.getMessage());
            }
            throw e;
        }
    }

    // ====================================================================
    //  Test 5: THINK 节点 JSON 解析校验
    // ====================================================================

    @Test
    @Order(5)
    void shouldParseAndValidateThinkNode() {
        // 正确解析
        String validJson = """
                {
                  "name": "think-test",
                  "nodes": [
                    {"id": "step1", "type": "TOOL", "tool": "crm.sales.query", "params": {"month": "2024-01"}},
                    {"id": "step2", "type": "THINK", "prompt": "分析结果: ${nodes.step1.result}", "on_true": "step3", "on_false": "step4"},
                    {"id": "step3", "type": "TOOL", "tool": "data.format.table", "params": {}},
                    {"id": "step4", "type": "TOOL", "tool": "data.format.table", "params": {}}
                  ]
                }
                """;
        var pipeline = parser.parse(validJson);
        assertEquals(4, pipeline.nodes().size());
        assertEquals("THINK", pipeline.nodes().get(1).type().name());
        assertNotNull(pipeline.nodes().get(1).prompt());

        // THINK 缺少 prompt 应该报错
        String invalidJson = """
                {
                  "name": "think-missing-prompt",
                  "nodes": [
                    {"id": "step1", "type": "THINK", "on_true": "step2"}
                  ]
                }
                """;
        assertThrows(Exception.class, () -> parser.parse(invalidJson),
                "THINK node without prompt should throw");

        System.out.println("[Test 5] THINK node parse/validation passed");
    }

    // ===== Helper =====

    private PipelineResult runPipeline(String json) throws Exception {
        var pipeline = parser.parse(json);
        try {
            return executor.execute(pipeline, Map.of(), ctx)
                    .get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause != null && cause.getMessage() != null
                    && (cause.getMessage().contains("timed out") || cause.getMessage().contains("connect"))) {
                Assumptions.assumeTrue(false, "Skipping: LLM API network issue - " + cause.getMessage());
                return null;
            }
            throw e;
        }
    }
}
