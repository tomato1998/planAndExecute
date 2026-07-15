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
 * Finance domain agent - handles finance-related queries and tasks.
 */
@Component
public class FinanceAgent extends DomainAgent {

    public FinanceAgent(LlmClient llmClient, PipelineParser pipelineParser,
                        PipelineExecutor pipelineExecutor, PluginRegistry pluginRegistry,
                        DomainMemory memoryService) {
        super(llmClient, pipelineParser, pipelineExecutor, pluginRegistry, memoryService);
    }

    @Override
    public String getId() {
        return "finance-agent";
    }

    @Override
    public String getName() {
        return "Finance Agent";
    }

    @Override
    public String getDomain() {
        return "finance";
    }

    @Override
    public List<Capability> getCapabilities() {
        return List.of(
                new Capability("finance.report", "Generate financial reports"),
                new Capability("finance.budget", "Budget analysis and planning")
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
                                "Finance query completed successfully.",
                                result.output(), duration);
                    } else {
                        return AgentResult.failure(
                                "Finance query failed: " + result.errorMessage(), duration);
                    }
                })
                .exceptionally(ex -> AgentResult.failure(
                        "Finance agent error: " + ex.getMessage(),
                        System.currentTimeMillis() - startTime));
    }
}
