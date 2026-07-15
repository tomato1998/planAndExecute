package com.smartemployee.observability;

import com.smartemployee.lobster.model.Status;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.stereotype.Component;

import java.util.concurrent.TimeUnit;

/**
 * Registers metrics for pipeline, LLM, plugin, and intent classification operations.
 * Uses Micrometer for Prometheus-compatible metrics.
 */
@Component
public class MetricsRegistry {

    private final MeterRegistry meterRegistry;

    public MetricsRegistry(MeterRegistry meterRegistry) {
        this.meterRegistry = meterRegistry;
    }

    /**
     * Record a pipeline execution.
     */
    public void recordPipelineExecution(String agentId, Status status, long durationMs) {
        meterRegistry.counter("pipeline.executions",
                "agent", agentId, "status", status.name()).increment();
        meterRegistry.timer("pipeline.duration", "agent", agentId)
                .record(durationMs, TimeUnit.MILLISECONDS);
    }

    /**
     * Record an LLM call.
     */
    public void recordLlmCall(String model, int tokens, long durationMs, boolean success) {
        meterRegistry.counter("llm.calls",
                "model", model, "success", String.valueOf(success)).increment();
        meterRegistry.summary("llm.tokens", "model", model).record(tokens);
        meterRegistry.timer("llm.duration", "model", model)
                .record(durationMs, TimeUnit.MILLISECONDS);
    }

    /**
     * Record a plugin call.
     */
    public void recordPluginCall(String plugin, Status status, long durationMs) {
        meterRegistry.counter("plugin.calls",
                "plugin", plugin, "status", status.name()).increment();
        meterRegistry.timer("plugin.duration", "plugin", plugin)
                .record(durationMs, TimeUnit.MILLISECONDS);
    }

    /**
     * Record an intent classification.
     */
    public void recordIntentClassification(String source, String agentId) {
        meterRegistry.counter("intent.classifications",
                "source", source, "agent", agentId).increment();
    }
}
