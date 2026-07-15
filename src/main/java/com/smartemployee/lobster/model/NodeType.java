package com.smartemployee.lobster.model;

/**
 * Pipeline node types.
 */
public enum NodeType {
    /** 工具/插件调用节点 */
    TOOL,
    /** 条件分支节点（静态 SpEL 表达式） */
    CONDITION,
    /** 并行执行节点 */
    PARALLEL,
    /** 人工审批闸点节点 */
    APPROVAL,
    /** 错误终止节点 */
    ERROR,
    /** LLM 动态决策节点：调用大模型根据前序结果判断后续执行路径 */
    THINK,
    /** Agent 调用节点：将子任务委派给另一个领域 Agent 执行 */
    AGENT
}
