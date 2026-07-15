package com.smartemployee.plugin;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 插件注册表，管理所有已注册的插件实例。
 * <p>
 * 提供两种查找方式：
 * <ul>
 *   <li><b>按插件名查找</b>：plugins Map，key=PluginMetadata.name()</li>
 *   <li><b>按能力名查找</b>：capabilityIndex Map，key=CapabilityInfo.name()（如 "crm.sales.query"）</li>
 * </ul>
 * <p>
 * 查找优先级：先查插件名 → 再查能力名。
 * 同时提供 LLM prompt 工具描述生成能力，用于大模型任务拆分时列出可用工具。
 */
@Component
public class PluginRegistry {

    private static final Logger log = LoggerFactory.getLogger(PluginRegistry.class);

    /** 插件名 → 插件实例的映射（key=PluginMetadata.name()） */
    private final Map<String, Plugin> plugins = new ConcurrentHashMap<>();
    /** 能力名 → 插件实例的索引（key=CapabilityInfo.name()，如 "crm.sales.query"） */
    private final Map<String, Plugin> capabilityIndex = new ConcurrentHashMap<>();

    /**
     * 注册插件。同时将插件的所有能力建立索引。
     */
    public void register(Plugin plugin) {
        PluginMetadata meta = plugin.metadata();
        plugins.put(meta.name(), plugin);

        // 建立能力索引：capabilityName → Plugin，方便按 tool 名查找
        if (meta.capabilities() != null) {
            for (PluginMetadata.CapabilityInfo cap : meta.capabilities()) {
                capabilityIndex.put(cap.name(), plugin);
            }
        }

        log.info("Registered plugin: {} (version {})", meta.name(), meta.version());
    }

    /**
     * 按工具/能力名查找插件。
     * 先查插件名（plugins Map），再查能力名（capabilityIndex）。
     */
    public Plugin getPlugin(String toolName) {
        Plugin plugin = plugins.get(toolName);
        if (plugin != null) {
            return plugin;
        }
        return capabilityIndex.get(toolName);
    }

    /**
     * 列出所有已注册的插件实例。
     */
    public List<Plugin> listPlugins() {
        return new ArrayList<>(plugins.values());
    }

    /**
     * 列出所有可用的工具名（插件名 + 能力名）。
     */
    public List<String> listAvailableTools() {
        Set<String> tools = new LinkedHashSet<>();
        tools.addAll(plugins.keySet());
        tools.addAll(capabilityIndex.keySet());
        return new ArrayList<>(tools);
    }

    /**
     * 生成可用工具的描述文本，用于 LLM prompt 中的工具列表。
     * 格式：
     * - 插件名: 插件描述
     *   - 能力名: 能力描述
     *   - 能力名: 能力描述
     */
    public String listAvailableToolsDescription() {
        StringBuilder sb = new StringBuilder();
        for (Plugin plugin : plugins.values()) {
            PluginMetadata meta = plugin.metadata();
            sb.append("- ").append(meta.name()).append(": ").append(meta.description()).append("\n");
            if (meta.capabilities() != null) {
                for (PluginMetadata.CapabilityInfo cap : meta.capabilities()) {
                    sb.append("  - ").append(cap.name()).append(": ").append(cap.description()).append("\n");
                }
            }
        }
        return sb.toString();
    }
}
