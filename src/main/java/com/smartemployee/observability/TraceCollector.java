package com.smartemployee.observability;

import com.smartemployee.lobster.model.NodeExecution;
import com.smartemployee.lobster.model.Status;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Collects and stores trace information for pipeline executions.
 */
@Component
public class TraceCollector {

    private static final Logger log = LoggerFactory.getLogger(TraceCollector.class);

    // In-memory trace storage (TODO: persist to database)
    private final Map<String, TraceRecord> traces = new ConcurrentHashMap<>();

    /**
     * Record a pipeline execution completion.
     */
    public void recordPipelineComplete(String executionId, Status status, long durationMs) {
        String traceId = TraceContext.currentTraceId();
        traces.computeIfAbsent(traceId != null ? traceId : executionId,
                k -> new TraceRecord(k, executionId, new ArrayList<>(), status.name(), durationMs));

        log.info("Pipeline trace recorded: executionId={}, status={}, duration={}ms",
                executionId, status, durationMs);
    }

    /**
     * Record a node execution step.
     */
    public void recordNodeExecution(String executionId, NodeExecution nodeExecution) {
        String traceId = TraceContext.currentTraceId();
        String key = traceId != null ? traceId : executionId;

        TraceRecord trace = traces.computeIfAbsent(key,
                k -> new TraceRecord(k, executionId, new ArrayList<>(), "RUNNING", 0));

        StepTrace step = new StepTrace(
                nodeExecution.nodeId(),
                "NODE",
                nodeExecution.status().name(),
                nodeExecution.startMs(),
                nodeExecution.endMs(),
                null,
                nodeExecution.result() != null ? nodeExecution.result().toString() : null,
                nodeExecution.errorMessage()
        );
        trace.steps().add(step);
    }

    /**
     * Get a trace by trace ID.
     */
    public TraceRecord getTrace(String traceId) {
        return traces.get(traceId);
    }

    /**
     * Get all traces.
     */
    public Collection<TraceRecord> getAllTraces() {
        return traces.values();
    }

    /**
     * Full trace record.
     */
    public record TraceRecord(
            String traceId,
            String executionId,
            List<StepTrace> steps,
            String status,
            long totalDurationMs
    ) {}
}
