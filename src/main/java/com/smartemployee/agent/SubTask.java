package com.smartemployee.agent;

import java.util.Map;

/**
 * 子任务定义，由 SupervisorAgent 拆解生成。
 * <p>
 * 每个子任务指定一个目标 Agent，由该 Agent 独立完成具体的业务工作。
 *
 * @param agentId  目标 Agent ID，如 "sales-agent"、"finance-agent"
 * @param task     任务的自然语言描述，传递给目标 Agent 的 handle() 方法
 * @param input    结构化输入参数（可包含前序子任务的输出结果）
 * @param parallel 是否与其他子任务并行执行（true=并行, false=串行等待前序完成）
 */
public record SubTask(
        String agentId,
        String task,
        Map<String, Object> input,
        boolean parallel
) {}
