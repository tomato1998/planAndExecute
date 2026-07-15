package com.smartemployee.plugin.impl;

import com.smartemployee.plugin.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * HTTP call plugin that makes outbound HTTP requests.
 * Injects idempotency key as a header for deduplication on the receiving end.
 */
@Component
public class HttpCallPlugin implements Plugin {

    private static final Logger log = LoggerFactory.getLogger(HttpCallPlugin.class);

    private static final PluginMetadata METADATA = new PluginMetadata(
            "http-call",
            "HTTP Call Plugin",
            "Make outbound HTTP/HTTPS requests to external APIs",
            "1.0.0",
            "smart-employee",
            List.of(
                    new PluginMetadata.CapabilityInfo("http.get", "Make HTTP GET request", List.of("url")),
                    new PluginMetadata.CapabilityInfo("http.post", "Make HTTP POST request", List.of("url", "body"))
            ),
            List.of("network:outbound"),
            List.of("*.internal.example.com", "api.example.com"),
            false
    );

    @Override
    public PluginMetadata metadata() {
        return METADATA;
    }

    @Override
    public CompletableFuture<Object> execute(String capability, Map<String, Object> params, PluginContext ctx) {
        log.info("HTTP Call Plugin executing: {} with params: {}, idempotencyKey: {}",
                capability, params, ctx.idempotencyKey());

        return CompletableFuture.supplyAsync(() -> {
            String url = params.getOrDefault("url", "").toString();

            // Validate URL against allowed domains
            if (!isAllowedDomain(url)) {
                return Map.of("error", "Domain not allowed: " + url);
            }

            // Mock HTTP call - in production this would use HttpClient
            return switch (capability) {
                case "http.get" -> mockHttpGet(url, ctx.idempotencyKey());
                case "http.post" -> mockHttpPost(url, params.get("body"), ctx.idempotencyKey());
                default -> Map.of("error", "Unknown capability: " + capability);
            };
        });
    }

    private Object mockHttpGet(String url, String idempotencyKey) {
        Map<String, Object> response = new HashMap<>();
        response.put("status", 200);
        response.put("url", url);
        response.put("idempotencyKey", idempotencyKey);
        response.put("body", Map.of("message", "Mock GET response"));
        return response;
    }

    private Object mockHttpPost(String url, Object body, String idempotencyKey) {
        Map<String, Object> response = new HashMap<>();
        response.put("status", 201);
        response.put("url", url);
        response.put("idempotencyKey", idempotencyKey);
        response.put("body", Map.of("message", "Mock POST response", "receivedBody", body));
        return response;
    }

    private boolean isAllowedDomain(String url) {
        if (url == null || url.isEmpty()) return false;
        // In production, validate against metadata().allowedDomains()
        // For mock purposes, allow all
        return true;
    }

    @Override
    public boolean healthCheck() {
        return true;
    }
}
