package com.smartemployee.agent;

import java.util.List;

/**
 * 任务计划，由 SupervisorAgent 通过 LLM 拆解生成。
 * <p>
 * 包含子任务列表和结果合并策略，指导 SupervisorAgent 如何编排多个子 Agent 的执行。
 *
 * @param summary      任务总体摘要（LLM 对用户请求的理解）
 * @param subTasks     子任务列表（按执行顺序排列，parallel=true 的任务可并发）
 * @param mergeStrategy 结果合并策略：
 *                      <ul>
 *                        <li>"concat"      - 将所有子任务结果拼接为字符串</li>
 *                        <li>"map"         - 按 agentId 索引为 Map{agentId -> result}</li>
 *                        <li>"llm_summary" - 再调用 LLM 对所有结果做智能摘要</li>
 *                      </ul>
 */
public record TaskPlan(
        String summary,
        List<SubTask> subTasks,
        String mergeStrategy
) {}
