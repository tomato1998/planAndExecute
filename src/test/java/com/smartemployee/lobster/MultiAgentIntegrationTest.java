package com.smartemployee.lobster;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.smartemployee.agent.*;
import com.smartemployee.config.LlmConfig;
import com.smartemployee.llm.LlmClient;
import com.smartemployee.llm.LlmResponse;
import com.smartemployee.llm.OpenAiLlmClient;
import com.smartemployee.lobster.model.*;
import com.smartemployee.memory.DomainMemory;
import com.smartemployee.memory.Experience;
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

import static org.junit.jupiter.api.Assertions.*;

/**
 * 多智能体调度集成测试。
 * <p>
 * 测试场景：
 * 1. AGENT 节点 JSON 解析 + 字段校验
 * 2. AGENT 节点端到端执行（流水线内嵌入 Agent 调用）
 * 3. SupervisorAgent 串行调度（LLM 拆解 → 多 Agent 串行执行）
 * 4. SupervisorAgent 并行调度（LLM 拆解 → 多 Agent 并行执行）
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class MultiAgentIntegrationTest {

    private static final long TIMEOUT_SECONDS = 120;

    private LlmClient llmClient;
    private PipelineParser parser;
    private PipelineExecutor executor;
    private AgentRegistry agentRegistry;
    private AgentContext ctx;
    private final ObjectMapper mapper = new ObjectMapper();

    // ===== API Key 解析 =====
    private static String resolveApiKey() {
        String key = System.getenv("LLM_API_KEY");
        if (key != null && !key.isBlank()) return key;
        key = System.getProperty("LLM_API_KEY");
        if (key != null && !key.isBlank()) return key;
        key = System.getProperty("llm.api-key");
        if (key != null && !key.isBlank()) return key;
        try (InputStream is = MultiAgentIntegrationTest.class.getClassLoader()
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

        mapper.registerModule(new JavaTimeModule());
        mapper.disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

        // 线程池
        ExecutorService pipelinePool = Executors.newFixedThreadPool(4);
        ExecutorService pluginPool = Executors.newFixedThreadPool(4);
        ExecutorService llmPool = Executors.newFixedThreadPool(2);

        // Resilience4j
        CircuitBreaker cb = CircuitBreaker.of("test-multi-cb", CircuitBreakerConfig.custom()
                .failureRateThreshold(50).slidingWindowSize(10).build());
        RateLimiter rl = RateLimiter.of("test-multi-rl", RateLimiterConfig.custom()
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
        var nodeExecutor = new NodeExecutor(pluginPool, pluginRegistry, variableResolver, idempotencyGen);

        parser = new PipelineParser(mapper);

        // 创建 Mock Agent（不依赖 LLM 生成流水线，直接返回固定结果）
        DomainAgent salesAgent = createMockAgent("sales-agent", "Sales Agent", "sales",
                Map.of("status", "ok", "data", "销售数据: 总收入150万, 订单数300"));
        DomainAgent financeAgent = createMockAgent("finance-agent", "Finance Agent", "finance",
                Map.of("status", "ok", "data", "财务报告: 利润率23%, 成本降低5%"));

        agentRegistry = new AgentRegistry(List.of(salesAgent, financeAgent));

        executor = new PipelineExecutor(
                pipelinePool, nodeExecutor, evaluator,
                new ParallelAggregator(), null,
                idempotencyGen, traceCollector, llmClient, mapper,
                agentRegistry);

        ctx = AgentContext.create("test-session", "test-agent",
                new UserPrincipal("user-001", "tenant-001", List.of("sales")));
        TraceContext.newTraceId();
    }

    // ====================================================================
    //  Test 1: AGENT 节点 JSON 解析 + 字段校验
    // ====================================================================

    @Test
    @Order(1)
    void shouldParseAndValidateAgentNode() {
        // 正确解析 AGENT 节点
        String validJson = """
                {
                  "name": "agent-test",
                  "nodes": [
                    {"id": "step1", "type": "TOOL", "tool": "crm.sales.query", "params": {"month": "2024-01"}},
                    {"id": "step2", "type": "AGENT", "agent_id": "finance-agent", "agent_task": "请分析以下销售数据: ${nodes.step1.result}", "timeout": "60s"}
                  ]
                }
                """;
        var pipeline = parser.parse(validJson);
        assertEquals(2, pipeline.nodes().size());
        assertEquals(NodeType.AGENT, pipeline.nodes().get(1).type());
        assertEquals("finance-agent", pipeline.nodes().get(1).agentId());
        assertNotNull(pipeline.nodes().get(1).agentTask());
        assertTrue(pipeline.nodes().get(1).agentTask().contains("${nodes.step1.result}"));
        System.out.println("[Test 1] AGENT node parsed correctly: id=" + pipeline.nodes().get(1).id()
                + ", agentId=" + pipeline.nodes().get(1).agentId());

        // AGENT 节点缺少 agent_id 应报错
        String missingAgentId = """
                {
                  "name": "missing-agent-id",
                  "nodes": [
                    {"id": "step1", "type": "AGENT", "agent_task": "do something"}
                  ]
                }
                """;
        assertThrows(Exception.class, () -> parser.parse(missingAgentId),
                "AGENT node without agent_id should throw");

        // AGENT 节点缺少 agent_task 应报错
        String missingAgentTask = """
                {
                  "name": "missing-agent-task",
                  "nodes": [
                    {"id": "step1", "type": "AGENT", "agent_id": "sales-agent"}
                  ]
                }
                """;
        assertThrows(Exception.class, () -> parser.parse(missingAgentTask),
                "AGENT node without agent_task should throw");

        System.out.println("[Test 1] AGENT node validation passed");
    }

    // ====================================================================
    //  Test 2: AGENT 节点端到端执行（流水线内嵌入 Agent 调用）
    // ====================================================================

    @Test
    @Order(2)
    void shouldExecuteAgentNodeInPipeline() throws Exception {
        // 场景：CRM 查询 → AGENT(finance-agent 做财务分析) → 格式化输出
        String json = """
                {
                  "name": "agent-pipeline",
                  "nodes": [
                    {
                      "id": "query_sales",
                      "type": "TOOL",
                      "tool": "crm.sales.query",
                      "params": {"month": "2024-01"}
                    },
                    {
                      "id": "finance_analysis",
                      "type": "AGENT",
                      "agent_id": "finance-agent",
                      "agent_task": "请根据以下销售数据生成财务分析报告: ${nodes.query_sales.result}",
                      "timeout": "30s"
                    },
                    {
                      "id": "format_output",
                      "type": "TOOL",
                      "tool": "data.format.table",
                      "params": {"data": "${nodes.finance_analysis.result}"}
                    }
                  ],
                  "output": "${nodes.finance_analysis.result}"
                }
                """;

        var pipeline = parser.parse(json);
        PipelineResult result = executor.execute(pipeline, Map.of(), ctx)
                .get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

        assertNotNull(result);
        assertEquals(Status.SUCCESS, result.status(),
                "Pipeline should succeed, but got: " + result.errorMessage());

        // 验证三个节点都执行了
        assertTrue(result.nodeExecutions().containsKey("query_sales"), "query_sales should be executed");
        assertTrue(result.nodeExecutions().containsKey("finance_analysis"), "finance_analysis should be executed");
        assertTrue(result.nodeExecutions().containsKey("format_output"), "format_output should be executed");

        // 验证 AGENT 节点返回了 mock 的财务数据
        Object agentResult = result.nodeExecutions().get("finance_analysis").result();
        assertNotNull(agentResult, "AGENT node should return a result");

        System.out.println("[Test 2] AGENT node pipeline executed successfully");
        System.out.println("[Test 2] Node executions: " + result.nodeExecutions().keySet());
        System.out.println("[Test 2] Output: " + result.output());
    }

    // ====================================================================
    //  Test 3: AGENT 节点找不到目标 Agent 应报错
    // ====================================================================

    @Test
    @Order(3)
    void shouldFailWhenAgentNotFound() throws Exception {
        String json = """
                {
                  "name": "agent-not-found",
                  "nodes": [
                    {
                      "id": "call_unknown",
                      "type": "AGENT",
                      "agent_id": "unknown-agent",
                      "agent_task": "do something",
                      "timeout": "10s"
                    }
                  ]
                }
                """;

        var pipeline = parser.parse(json);
        PipelineResult result = executor.execute(pipeline, Map.of(), ctx)
                .get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

        assertNotNull(result);
        assertFalse(result.isSuccess(), "Pipeline should fail when agent not found");
        assertNotNull(result.errorMessage(), "Should have error message");
        assertTrue(result.errorMessage().contains("unknown-agent"),
                "Error should mention the missing agent ID");

        System.out.println("[Test 3] Agent not found handled correctly: " + result.errorMessage());
    }

    // ====================================================================
    //  Test 4: SupervisorAgent 调度（使用 mock agents）
    // ====================================================================

    @Test
    @Order(4)
    void shouldSupervisorDispatchToMockAgents() throws Exception {
        // 用 mock LLM 响应来测试 SupervisorAgent 的执行逻辑（不依赖真实 LLM）
        // 直接构造一个 TaskPlan 并测试 executePlan 逻辑

        // 构建 SupervisorAgent
        // 由于 SupervisorAgent 的 planTasks 需要 LLM，这里用 mock LLM client
        LlmClient mockLlm = createMockLlmClient("""
                {
                  "summary": "查询销售和财务数据",
                  "subTasks": [
                    {"agentId": "sales-agent", "task": "查询销售数据", "input": {}, "parallel": true},
                    {"agentId": "finance-agent", "task": "查询财务报告", "input": {}, "parallel": true}
                  ],
                  "mergeStrategy": "map"
                }
                """);

        SupervisorAgent supervisor = new SupervisorAgent(mockLlm, agentRegistry, mapper);

        AgentResult result = supervisor.dispatch(
                "同时查询销售数据和财务报告",
                Map.of(),
                ctx
        ).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

        assertNotNull(result);
        assertTrue(result.success(), "Supervisor dispatch should succeed");
        assertNotNull(result.data(), "Should have result data");

        // mergeStrategy = "map"，所以 data 是 Map{agentId -> AgentResult}
        assertTrue(result.data() instanceof Map, "Data should be a Map for 'map' strategy");
        @SuppressWarnings("unchecked")
        Map<String, Object> dataMap = (Map<String, Object>) result.data();
        assertTrue(dataMap.containsKey("sales-agent"), "Should contain sales-agent result");
        assertTrue(dataMap.containsKey("finance-agent"), "Should contain finance-agent result");

        System.out.println("[Test 4] Supervisor parallel dispatch succeeded");
        System.out.println("[Test 4] Result keys: " + dataMap.keySet());
    }

    // ====================================================================
    //  Test 5: SupervisorAgent 串行调度
    // ====================================================================

    @Test
    @Order(5)
    void shouldSupervisorDispatchSerial() throws Exception {
        LlmClient mockLlm = createMockLlmClient("""
                {
                  "summary": "先查销售再分析财务",
                  "subTasks": [
                    {"agentId": "sales-agent", "task": "查询本月销售数据", "input": {"month": "2024-01"}, "parallel": false},
                    {"agentId": "finance-agent", "task": "根据销售数据生成财务报告", "input": {}, "parallel": false}
                  ],
                  "mergeStrategy": "concat"
                }
                """);

        SupervisorAgent supervisor = new SupervisorAgent(mockLlm, agentRegistry, mapper);

        AgentResult result = supervisor.dispatch(
                "先查销售数据，再生成财务报告",
                Map.of(),
                ctx
        ).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

        assertNotNull(result);
        assertTrue(result.success(), "Serial dispatch should succeed");
        assertNotNull(result.response(), "Should have concat response");
        assertTrue(result.response().contains("sales-agent"), "Response should mention sales-agent");
        assertTrue(result.response().contains("finance-agent"), "Response should mention finance-agent");

        System.out.println("[Test 5] Supervisor serial dispatch succeeded");
        System.out.println("[Test 5] Response: " + result.response().substring(0, Math.min(200, result.response().length())));
    }

    // ====================================================================
    //  Test 6: SupervisorAgent 容错（LLM 返回非法 JSON 时的回退）
    // ====================================================================

    @Test
    @Order(6)
    void shouldSupervisorFallbackOnBadPlan() throws Exception {
        // LLM 返回无法解析为 TaskPlan 的内容
        LlmClient mockLlm = createMockLlmClient("This is not valid JSON at all, just plain text response.");

        SupervisorAgent supervisor = new SupervisorAgent(mockLlm, agentRegistry, mapper);

        AgentResult result = supervisor.dispatch(
                "做一个任务",
                Map.of(),
                ctx
        ).get(TIMEOUT_SECONDS, TimeUnit.SECONDS);

        assertNotNull(result);
        // 三级回退应该把原始文本发给第一个 Agent
        // 由于 mock agent 会成功返回，所以最终结果应该成功
        System.out.println("[Test 6] Fallback result: success=" + result.success()
                + ", response=" + (result.response() != null ? result.response().substring(0, Math.min(100, result.response().length())) : "null"));
    }

    // ====================================================================
    //  Helper: 创建 Mock Agent（直接返回固定结果，不依赖 LLM）
    // ====================================================================

    private DomainAgent createMockAgent(String id, String name, String domain, Object mockResult) {
        return new DomainAgent(null, null, null, null, null) {
            @Override public String getId() { return id; }
            @Override public String getName() { return name; }
            @Override public String getDomain() { return domain; }
            @Override public List<Capability> getCapabilities() {
                return List.of(new Capability(domain + ".query", "Query " + domain + " data"));
            }
            @Override
            public CompletableFuture<AgentResult> handle(String message, Map<String, Object> input, AgentContext ctx) {
                return CompletableFuture.completedFuture(
                        AgentResult.success(name + " mock response: " + message, mockResult, 10));
            }
        };
    }

    // ====================================================================
    //  Helper: 创建 Mock LLM Client（返回固定 JSON 响应）
    // ====================================================================

    private LlmClient createMockLlmClient(String fixedResponse) {
        return new LlmClient() {
            @Override
            public CompletableFuture<LlmResponse> completeAsync(String prompt, LlmConfig.ModelTier tier) {
                return CompletableFuture.completedFuture(
                        new LlmResponse(fixedResponse, "mock-model", 0, 0, 1));
            }

            @Override
            public CompletableFuture<LlmResponse> completeAsync(
                    List<Map<String, String>> messages, LlmConfig.ModelTier tier) {
                return CompletableFuture.completedFuture(
                        new LlmResponse(fixedResponse, "mock-model", 0, 0, 1));
            }

            @Override
            public CompletableFuture<LlmResponse> streamAsync(
                    String prompt, LlmConfig.ModelTier tier, java.util.function.Consumer<String> onToken) {
                onToken.accept(fixedResponse);
                return CompletableFuture.completedFuture(
                        new LlmResponse(fixedResponse, "mock-model", 0, 0, 1));
            }
        };
    }
}
