package com.smartemployee.agent;

import com.smartemployee.plugin.PluginContext;
import com.smartemployee.security.UserPrincipal;

import java.util.UUID;

/**
 * Context for agent execution, carrying trace, session, and user information.
 */
public record AgentContext(
        String traceId,
        String sessionId,
        String agentId,
        UserPrincipal user
) {
    /**
     * Create a new AgentContext with a generated trace ID.
     */
    public static AgentContext create(String sessionId, String agentId, UserPrincipal user) {
        return new AgentContext(
                "trace-" + UUID.randomUUID().toString().replace("-", "").substring(0, 16),
                sessionId,
                agentId,
                user
        );
    }

    /**
     * Convert to PluginContext for plugin execution.
     */
    public PluginContext toPluginContext() {
        return new PluginContext(traceId, sessionId, agentId, null, user);
    }
}
