package com.smartemployee.plugin;

import java.util.List;

/**
 * Plugin metadata including capabilities, permissions, and configuration.
 */
public record PluginMetadata(
        String name,
        String displayName,
        String description,
        String version,
        String owner,
        List<CapabilityInfo> capabilities,
        List<String> permissions,
        List<String> allowedDomains,
        boolean requiresApproval
) {
    /**
     * Capability information within a plugin.
     */
    public record CapabilityInfo(
            String name,
            String description,
            List<String> requiredParams
    ) {}
}
