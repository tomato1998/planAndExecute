package com.smartemployee.plugin;

import com.smartemployee.security.UserPrincipal;

/**
 * Context passed to plugin execution, including trace, session, agent info,
 * and idempotency key for deduplication.
 */
public record PluginContext(
        String traceId,
        String sessionId,
        String agentId,
        String idempotencyKey,
        UserPrincipal user
) {
    /**
     * Create a new PluginContext with a different idempotency key.
     */
    public PluginContext withIdempotencyKey(String key) {
        return new PluginContext(traceId, sessionId, agentId, key, user);
    }

    /**
     * Create a PluginContext with a new user principal.
     */
    public PluginContext withUser(UserPrincipal user) {
        return new PluginContext(traceId, sessionId, agentId, idempotencyKey, user);
    }
}
