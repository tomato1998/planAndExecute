package com.smartemployee.plugin;

import jakarta.annotation.PostConstruct;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;

/**
 * 插件生命周期管理器。
 * <p>
 * 职责：
 * <ul>
 *   <li><b>自动发现</b>：通过 Spring 依赖注入自动发现所有 Plugin 实现</li>
 *   <li><b>启动注册</b>：@PostConstruct 阶段将所有插件注册到 PluginRegistry</li>
 *   <li><b>健康检查</b>：定期调用插件的 healthCheck() 方法监控可用性</li>
 * </ul>
 */
@Component
public class PluginManager {

    private static final Logger log = LoggerFactory.getLogger(PluginManager.class);

    /** 插件注册表 */
    private final PluginRegistry pluginRegistry;
    /** Spring 自动注入的所有 Plugin 实现 */
    private final List<Plugin> plugins;

    public PluginManager(PluginRegistry pluginRegistry, List<Plugin> plugins) {
        this.pluginRegistry = pluginRegistry;
        this.plugins = plugins;
    }

    /**
     * 启动时自动注册所有已发现的插件。
     * 单个插件注册失败不影响其他插件。
     */
    @PostConstruct
    public void init() {
        log.info("Initializing {} plugins...", plugins.size());
        for (Plugin plugin : plugins) {
            try {
                pluginRegistry.register(plugin);
            } catch (Exception e) {
                log.error("Failed to register plugin: {}", plugin.metadata().name(), e);
            }
        }
        log.info("Plugin initialization complete. {} plugins registered.", pluginRegistry.listPlugins().size());
    }

    /**
     * 对所有已注册插件执行健康检查。
     * 检查失败的插件记录警告日志，不删除。
     */
    public void healthCheck() {
        for (Plugin plugin : pluginRegistry.listPlugins()) {
            try {
                boolean healthy = plugin.healthCheck();
                if (!healthy) {
                    log.warn("Plugin '{}' health check failed", plugin.metadata().name());
                }
            } catch (Exception e) {
                log.error("Plugin '{}' health check error", plugin.metadata().name(), e);
            }
        }
    }
}
