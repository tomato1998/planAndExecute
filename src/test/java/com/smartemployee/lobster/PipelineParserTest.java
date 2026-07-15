package com.smartemployee.lobster;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.smartemployee.lobster.model.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for PipelineParser.
 */
class PipelineParserTest {

    private PipelineParser parser;

    @BeforeEach
    void setUp() {
        ObjectMapper mapper = new ObjectMapper();
        mapper.registerModule(new JavaTimeModule());
        parser = new PipelineParser(mapper);
    }

    @Test
    void shouldParseSimplePipeline() {
        String json = """
                {
                  "name": "Test Pipeline",
                  "description": "A simple test pipeline",
                  "nodes": [
                    {
                      "id": "step-1",
                      "type": "tool",
                      "tool": "crm.sales.query",
                      "params": {"month": "January"},
                      "timeout": "15s"
                    }
                  ],
                  "output": "${nodes.step-1.result}",
                  "timeout": "30s"
                }
                """;

        Pipeline pipeline = parser.parse(json);

        assertEquals("Test Pipeline", pipeline.name());
        assertEquals(1, pipeline.nodes().size());
        assertEquals("step-1", pipeline.nodes().get(0).id());
        assertEquals(NodeType.TOOL, pipeline.nodes().get(0).type());
        assertEquals("crm.sales.query", pipeline.nodes().get(0).tool());
        assertEquals(Duration.ofSeconds(30), pipeline.timeout());
    }

    @Test
    void shouldParsePipelineWithCondition() {
        String json = """
                {
                  "name": "Conditional Pipeline",
                  "nodes": [
                    {
                      "id": "query",
                      "type": "tool",
                      "tool": "crm.sales.query",
                      "params": {"month": "last"},
                      "timeout": "15s"
                    },
                    {
                      "id": "check",
                      "type": "condition",
                      "condition": "${nodes.query.result.revenue} > 0",
                      "on_true": "format",
                      "on_false": "error-node"
                    },
                    {
                      "id": "format",
                      "type": "tool",
                      "tool": "data.format.table",
                      "params": {"data": "${nodes.query.result}"},
                      "timeout": "10s"
                    },
                    {
                      "id": "error-node",
                      "type": "error",
                      "message": "No data found"
                    }
                  ],
                  "output": "${nodes.format.result}"
                }
                """;

        Pipeline pipeline = parser.parse(json);

        assertEquals("Conditional Pipeline", pipeline.name());
        assertEquals(4, pipeline.nodes().size());

        PipelineNode conditionNode = pipeline.nodes().get(1);
        assertEquals(NodeType.CONDITION, conditionNode.type());
        assertEquals("format", conditionNode.onTrue());
        assertEquals("error-node", conditionNode.onFalse());

        PipelineNode errorNode = pipeline.nodes().get(3);
        assertEquals(NodeType.ERROR, errorNode.type());
        assertEquals("No data found", errorNode.errorMessage());
    }

    @Test
    void shouldParsePipelineWithRetry() {
        String json = """
                {
                  "name": "Retry Pipeline",
                  "nodes": [
                    {
                      "id": "flaky-call",
                      "type": "tool",
                      "tool": "http.get",
                      "params": {"url": "https://api.example.com"},
                      "timeout": "10s",
                      "retry": {"max": 3, "backoff": "exponential", "initialMs": 1000}
                    }
                  ]
                }
                """;

        Pipeline pipeline = parser.parse(json);

        PipelineNode node = pipeline.nodes().get(0);
        assertNotNull(node.retry());
        assertEquals(3, node.retry().max());
        assertEquals(BackoffType.EXPONENTIAL, node.retry().backoff());
        assertEquals(1000, node.retry().initialMs());
    }

    @Test
    void shouldParseParallelNode() {
        String json = """
                {
                  "name": "Parallel Pipeline",
                  "nodes": [
                    {
                      "id": "parallel-step",
                      "type": "parallel",
                      "branches": [
                        {
                          "id": "branch-a",
                          "type": "tool",
                          "tool": "crm.sales.query",
                          "params": {"quarter": "Q1"},
                          "timeout": "15s"
                        },
                        {
                          "id": "branch-b",
                          "type": "tool",
                          "tool": "crm.sales.query",
                          "params": {"quarter": "Q2"},
                          "timeout": "15s"
                        }
                      ],
                      "aggregation": "all_success",
                      "timeout": "20s"
                    }
                  ]
                }
                """;

        Pipeline pipeline = parser.parse(json);

        PipelineNode parallelNode = pipeline.nodes().get(0);
        assertEquals(NodeType.PARALLEL, parallelNode.type());
        assertEquals(2, parallelNode.branches().size());
        assertEquals("all_success", parallelNode.aggregation());
    }

    @Test
    void shouldRejectInvalidJson() {
        assertThrows(Exception.class, () -> parser.parse("not json"));
    }

    @Test
    void shouldRejectMissingNodes() {
        String json = """
                {
                  "name": "Bad Pipeline"
                }
                """;

        assertThrows(Exception.class, () -> parser.parse(json));
    }

    @Test
    void shouldRejectDuplicateNodeIds() {
        String json = """
                {
                  "name": "Duplicate IDs",
                  "nodes": [
                    {"id": "step-1", "type": "tool", "tool": "test", "timeout": "10s"},
                    {"id": "step-1", "type": "tool", "tool": "test", "timeout": "10s"}
                  ]
                }
                """;

        assertThrows(Exception.class, () -> parser.parse(json));
    }
}
