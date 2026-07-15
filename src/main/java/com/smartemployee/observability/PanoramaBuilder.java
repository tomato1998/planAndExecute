package com.smartemployee.observability;

import org.springframework.stereotype.Component;

/**
 * Builds a panorama view of a pipeline execution trace for visualization.
 */
@Component
public class PanoramaBuilder {

    /**
     * Build a human-readable panorama of the trace.
     */
    public String buildPanorama(TraceCollector.TraceRecord trace) {
        if (trace == null) {
            return "Trace not found";
        }

        StringBuilder sb = new StringBuilder();
        sb.append("=== Pipeline Execution Panorama ===\n");
        sb.append("Trace ID: ").append(trace.traceId()).append("\n");
        sb.append("Execution ID: ").append(trace.executionId()).append("\n");
        sb.append("Status: ").append(trace.status()).append("\n");
        sb.append("Total Duration: ").append(trace.totalDurationMs()).append("ms\n");
        sb.append("Steps: ").append(trace.steps().size()).append("\n\n");

        for (int i = 0; i < trace.steps().size(); i++) {
            StepTrace step = trace.steps().get(i);
            sb.append(String.format("[%d] %s (%s)\n", i + 1, step.nodeId(), step.nodeType()));
            sb.append(String.format("    Status: %s, Duration: %dms\n", step.status(), step.durationMs()));
            if (step.outputSummary() != null) {
                sb.append("    Output: ").append(truncate(step.outputSummary(), 200)).append("\n");
            }
            if (step.errorMessage() != null) {
                sb.append("    Error: ").append(step.errorMessage()).append("\n");
            }
        }

        return sb.toString();
    }

    private String truncate(String s, int maxLen) {
        if (s == null) return "";
        return s.length() > maxLen ? s.substring(0, maxLen) + "..." : s;
    }
}
