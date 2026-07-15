package com.smartemployee.lobster;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.smartemployee.agent.AgentContext;
import com.smartemployee.lobster.model.*;
import com.smartemployee.observability.TraceCollector;
import com.smartemployee.plugin.*;
import com.smartemployee.security.UserPrincipal;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.*;
import java.util.concurrent.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for PipelineExecutor.
 */
class PipelineExecutorTest {

    private PipelineParser parser;
    private PipelineExecutor executor;
    private PluginRegistry pluginRegistry;

    @BeforeEach
    void setUp() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        parser = new PipelineParser(mapper);

        ExpressionEvaluator evaluator = new ExpressionEvaluator();
        VariableResolver variableResolver = new VariableResolver(evaluator);
        IdempotencyKeyGenerator idempotencyGen = new IdempotencyKeyGenerator();

        ExecutorService pipelinePool = Executors.newFixedThreadPool(4);
        ExecutorService pluginPool = Executors.newFixedThreadPool(4);

        pluginRegistry = new PluginRegistry();

        // Register a mock plugin
        Plugin mockPlugin = createMockPlugin();
        pluginRegistry.register(mockPlugin);

        NodeExecutor nodeExecutor = new NodeExecutor(pluginPool, pluginRegistry, variableResolver, idempotencyGen);
        ParallelAggregator parallelAggregator = new ParallelAggregator();
        TraceCollector traceCollector = new TraceCollector();

        // Create a minimal approval gate (won't be tested without Redis)
        ApprovalGate approvalGate = null;

        executor = new PipelineExecutor(
                pipelinePool, nodeExecutor, evaluator, parallelAggregator,
                approvalGate, idempotencyGen, traceCollector,
                null /* llmClient not needed for unit tests */, new com.fasterxml.jackson.databind.ObjectMapper(),
                null /* agentRegistry not needed for unit tests */
        );
    }

    @Test
    void shouldExecuteSimpleToolPipeline() throws Exception {
        String json = """
                {
                  "name": "Simple Tool",
                  "nodes": [
                    {
                      "id": "step-1",
                      "type": "tool",
                      "tool": "mock.tool",
                      "params": {"key": "value"},
                      "timeout": "10s"
                    }
                  ],
                  "output": "${nodes.step-1.result}"
                }
                """;

        Pipeline pipeline = parser.parse(json);
        AgentContext ctx = AgentContext.create("test-session", "test-agent",
                new UserPrincipal("user1", "tenant1", List.of("user")));

        CompletableFuture<PipelineResult> future = executor.execute(pipeline, Map.of("key", "value"), ctx);
        PipelineResult result = future.get(5, TimeUnit.SECONDS);

        assertNotNull(result);
        assertTrue(result.isSuccess());
        assertEquals(Status.SUCCESS, result.status());
    }

    @Test
    void shouldExecuteConditionBranch() throws Exception {
        String json = """
                {
                  "name": "Condition Pipeline",
                  "nodes": [
                    {
                      "id": "step-1",
                      "type": "tool",
                      "tool": "mock.tool",
                      "params": {"returnTrue": true},
                      "timeout": "10s"
                    },
                    {
                      "id": "check",
                      "type": "condition",
                      "condition": "${nodes.step-1.result.success} != null",
                      "on_true": "success-path",
                      "on_false": "error-path"
                    },
                    {
                      "id": "success-path",
                      "type": "tool",
                      "tool": "mock.tool",
                      "params": {"path": "success"},
                      "timeout": "10s"
                    },
                    {
                      "id": "error-path",
                      "type": "error",
                      "message": "Condition was false"
                    }
                  ],
                  "output": "${nodes.success-path.result}"
                }
                """;

        Pipeline pipeline = parser.parse(json);
        AgentContext ctx = AgentContext.create("test-session", "test-agent",
                new UserPrincipal("user1", "tenant1", List.of("user")));

        CompletableFuture<PipelineResult> future = executor.execute(pipeline, Map.of(), ctx);
        PipelineResult result = future.get(5, TimeUnit.SECONDS);

        assertNotNull(result);
        assertTrue(result.isSuccess());
    }

    @Test
    void shouldFailOnErrorNode() throws Exception {
        String json = """
                {
                  "name": "Error Pipeline",
                  "nodes": [
                    {
                      "id": "error-node",
                      "type": "error",
                      "message": "Something went wrong"
                    }
                  ]
                }
                """;

        Pipeline pipeline = parser.parse(json);
        AgentContext ctx = AgentContext.create("test-session", "test-agent",
                new UserPrincipal("user1", "tenant1", List.of("user")));

        CompletableFuture<PipelineResult> future = executor.execute(pipeline, Map.of(), ctx);
        PipelineResult result = future.get(5, TimeUnit.SECONDS);

        assertNotNull(result);
        assertFalse(result.isSuccess());
        assertNotNull(result.errorMessage());
    }

    private Plugin createMockPlugin() {
        return new Plugin() {
            @Override
            public PluginMetadata metadata() {
                return new PluginMetadata(
                        "mock", "Mock Plugin", "Mock plugin for testing",
                        "1.0", "test",
                        List.of(new PluginMetadata.CapabilityInfo("mock.tool", "Mock tool", List.of())),
                        List.of(), List.of(), false
                );
            }

            @Override
            public CompletableFuture<Object> execute(String capability, Map<String, Object> params, PluginContext ctx) {
                return CompletableFuture.completedFuture(
                        Map.of("success", true, "params", params, "idempotencyKey", ctx.idempotencyKey())
                );
            }

            @Override
            public boolean healthCheck() {
                return true;
            }
        };
    }
}
