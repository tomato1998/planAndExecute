package com.smartemployee.agent;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Agent 注册表，管理所有领域 Agent 实例。
 * <p>
 * 在启动时通过 Spring 依赖注入自动发现所有 DomainAgent 实现，
 * 按 agent.getId() 建立索引，运行时根据 agentId 查找并调用对应 Agent。
 */
@Component
public class AgentRegistry {

    private static final Logger log = LoggerFactory.getLogger(AgentRegistry.class);

    /** agentId → DomainAgent 实例的映射 */
    private final Map<String, DomainAgent> agents = new ConcurrentHashMap<>();

    /**
     * 启动时自动注册所有已发现的 Agent。
     * 通过 Spring 依赖注入自动收集所有 DomainAgent 实现。
     */
    public AgentRegistry(List<DomainAgent> agentList) {
        for (DomainAgent agent : agentList) {
            agents.put(agent.getId(), agent);
            log.info("Registered agent: {} - {}", agent.getId(), agent.getName());
        }
    }

    /**
     * 根据 Agent ID 查找对应的领域 Agent。
     */
    public DomainAgent getAgent(String agentId) {
        return agents.get(agentId);
    }

    /**
     * 列出所有已注册的领域 Agent。
     */
    public List<DomainAgent> listAgents() {
        return List.copyOf(agents.values());
    }
}
