package com.smartemployee.agent.impl;

import com.smartemployee.agent.*;
import com.smartemployee.llm.LlmClient;
import com.smartemployee.lobster.PipelineExecutor;
import com.smartemployee.lobster.PipelineParser;
import com.smartemployee.lobster.model.PipelineResult;
import com.smartemployee.memory.DomainMemory;
import com.smartemployee.plugin.PluginRegistry;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Sales domain agent - handles sales-related queries and tasks.
 */
@Component
public class SalesAgent extends DomainAgent {

    public SalesAgent(LlmClient llmClient, PipelineParser pipelineParser,
                      PipelineExecutor pipelineExecutor, PluginRegistry pluginRegistry,
                      DomainMemory memoryService) {
        super(llmClient, pipelineParser, pipelineExecutor, pluginRegistry, memoryService);
    }

    @Override
    public String getId() {
        return "sales-agent";
    }

    @Override
    public String getName() {
        return "Sales Agent";
    }

    @Override
    public String getDomain() {
        return "sales";
    }

    @Override
    public List<Capability> getCapabilities() {
        return List.of(
                new Capability("sales.query", "Query sales data and reports"),
                new Capability("sales.analysis", "Analyze sales trends and metrics")
        );
    }

    @Override
    public CompletableFuture<AgentResult> handle(String message, Map<String, Object> input, AgentContext ctx) {
        long startTime = System.currentTimeMillis();

        return runGeneratedPipeline(message, input, ctx)
                .thenApply(result -> {
                    long duration = System.currentTimeMillis() - startTime;
                    if (result.isSuccess()) {
                        return AgentResult.success(
                                "Sales query completed successfully.",
                                result.output(), duration);
                    } else {
                        return AgentResult.failure(
                                "Sales query failed: " + result.errorMessage(), duration);
                    }
                })
                .exceptionally(ex -> AgentResult.failure(
                        "Sales agent error: " + ex.getMessage(),
                        System.currentTimeMillis() - startTime));
    }
}
