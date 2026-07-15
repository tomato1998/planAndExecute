package com.smartemployee.plugin.impl;

import com.smartemployee.plugin.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Data formatting plugin. Formats data into tables, summaries, etc.
 */
@Component
public class DataFormatPlugin implements Plugin {

    private static final Logger log = LoggerFactory.getLogger(DataFormatPlugin.class);

    private static final PluginMetadata METADATA = new PluginMetadata(
            "data-format",
            "Data Format Plugin",
            "Format data into tables, summaries, and other display formats",
            "1.0.0",
            "smart-employee",
            List.of(
                    new PluginMetadata.CapabilityInfo("data.format.table", "Format data as a table", List.of("data")),
                    new PluginMetadata.CapabilityInfo("data.format.summary", "Generate data summary", List.of("data"))
            ),
            List.of(),
            List.of(),
            false
    );

    @Override
    public PluginMetadata metadata() {
        return METADATA;
    }

    @Override
    public CompletableFuture<Object> execute(String capability, Map<String, Object> params, PluginContext ctx) {
        log.info("Data Format Plugin executing: {} with params: {}", capability, params);

        return CompletableFuture.supplyAsync(() -> {
            // If "data" key is present, use it; otherwise use the whole params as data
            Object data = params.containsKey("data") ? params.get("data") : params;
            return switch (capability) {
                case "data.format.table" -> formatAsTable(data);
                case "data.format.summary" -> formatAsSummary(data);
                default -> Map.of("error", "Unknown capability: " + capability);
            };
        });
    }

    private Object formatAsTable(Object data) {
        if (data instanceof Map<?, ?> map) {
            StringBuilder sb = new StringBuilder();
            sb.append("+-------------------+-------------------+\n");
            sb.append("| Key               | Value             |\n");
            sb.append("+-------------------+-------------------+\n");
            for (var entry : map.entrySet()) {
                sb.append(String.format("| %-17s | %-17s |\n",
                        truncate(entry.getKey() != null ? entry.getKey().toString() : "null", 17),
                        truncate(entry.getValue() != null ? entry.getValue().toString() : "null", 17)));
            }
            sb.append("+-------------------+-------------------+\n");
            return sb.toString();
        }
        return data;
    }

    private Object formatAsSummary(Object data) {
        if (data instanceof Map<?, ?> map) {
            return Map.of(
                    "totalFields", map.size(),
                    "keys", map.keySet().stream().toList(),
                    "summary", map.toString()
            );
        }
        return Map.of("summary", data != null ? data.toString() : "null");
    }

    private String truncate(String s, int maxLen) {
        return s.length() > maxLen ? s.substring(0, maxLen - 3) + "..." : s;
    }

    @Override
    public boolean healthCheck() {
        return true;
    }
}
