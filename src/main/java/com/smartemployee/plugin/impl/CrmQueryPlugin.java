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
 * Mock CRM query plugin for demonstration purposes.
 * Simulates querying CRM system for sales data.
 */
@Component
public class CrmQueryPlugin implements Plugin {

    private static final Logger log = LoggerFactory.getLogger(CrmQueryPlugin.class);

    private static final PluginMetadata METADATA = new PluginMetadata(
            "crm-query",
            "CRM Query Plugin",
            "Query customer relationship management system",
            "1.0.0",
            "smart-employee",
            List.of(
                    new PluginMetadata.CapabilityInfo("crm.sales.query", "Query sales data from CRM", List.of("month")),
                    new PluginMetadata.CapabilityInfo("crm.customer.query", "Query customer info from CRM", List.of("customerId"))
            ),
            List.of("crm:read"),
            List.of(),
            false
    );

    @Override
    public PluginMetadata metadata() {
        return METADATA;
    }

    @Override
    public CompletableFuture<Object> execute(String capability, Map<String, Object> params, PluginContext ctx) {
        log.info("CRM Query Plugin executing: {} with params: {}, idempotencyKey: {}",
                capability, params, ctx.idempotencyKey());

        return CompletableFuture.supplyAsync(() -> {
            // Simulate CRM query
            return switch (capability) {
                case "crm.sales.query" -> mockSalesQuery(params);
                case "crm.customer.query" -> mockCustomerQuery(params);
                default -> Map.of("error", "Unknown capability: " + capability);
            };
        });
    }

    private Object mockSalesQuery(Map<String, Object> params) {
        String month = params.getOrDefault("month", "current").toString();
        String department = params.getOrDefault("department", "all").toString();

        Map<String, Object> result = new HashMap<>();
        result.put("month", month);
        result.put("department", department);
        result.put("revenue", 1500000.0);
        result.put("count", 42);
        result.put("items", List.of(
                Map.of("product", "Product A", "amount", 800000),
                Map.of("product", "Product B", "amount", 700000)
        ));
        return result;
    }

    private Object mockCustomerQuery(Map<String, Object> params) {
        String customerId = params.getOrDefault("customerId", "unknown").toString();
        return Map.of(
                "customerId", customerId,
                "name", "Mock Customer",
                "tier", "Gold",
                "totalPurchases", 5000000.0
        );
    }

    @Override
    public boolean healthCheck() {
        return true;
    }
}
