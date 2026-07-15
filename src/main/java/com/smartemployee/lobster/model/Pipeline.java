package com.smartemployee.lobster.model;

import java.time.Duration;
import java.util.List;

/**
 * A complete pipeline definition containing a sequence of nodes.
 */
public record Pipeline(
        String name,
        String description,
        List<PipelineNode> nodes,
        String output,
        Duration timeout
) {

    /**
     * Find a node by its ID.
     */
    public PipelineNode findNode(String nodeId) {
        return nodes.stream()
                .filter(n -> n.id().equals(nodeId))
                .findFirst()
                .orElse(null);
    }

    /**
     * Get the default timeout for the pipeline.
     */
    public Duration effectiveTimeout() {
        return timeout != null ? timeout : Duration.ofSeconds(30);
    }
}
