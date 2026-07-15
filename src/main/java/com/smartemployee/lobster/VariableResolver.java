package com.smartemployee.lobster;

import org.springframework.stereotype.Component;

import java.util.HashMap;
import java.util.Map;

/**
 * 变量解析器，封装 ExpressionEvaluator 的便捷调用接口。
 * <p>
 * 主要用于流水线节点参数的变量插值，例如：
 * <pre>
 * params: {
 *   "month": "${input.month}",
 *   "data":  "${nodes.step1.result.records}"
 * }
 * </pre>
 * 解析后替换为实际值。
 */
@Component
public class VariableResolver {

    /** 底层表达式求值器，提供 SpEL + ${} 变量解析能力 */
    private final ExpressionEvaluator evaluator;

    public VariableResolver(ExpressionEvaluator evaluator) {
        this.evaluator = evaluator;
    }

    /**
     * 解析单个变量表达式。
     * - 纯文本（不含 ${}）：直接返回原值
     * - 单变量（如 ${input.month}）：直接路径解析
     * - 复杂表达式（如 ${nodes.x.result + nodes.y.result}）：SpEL 求值
     */
    public Object resolve(String expression, Map<String, Object> contextData) {
        if (expression == null || !expression.contains("${")) {
            return expression; // Plain text, return as-is
        }
        return evaluator.evaluate(expression, contextData);
    }

    /**
     * 批量解析参数 Map 中所有值。
     * 对每个值递归解析：String 类型包含 ${} 则解析，其他类型原样返回。
     */
    public Map<String, Object> resolveAll(Map<String, Object> params, Map<String, Object> contextData) {
        if (params == null || params.isEmpty()) {
            return Map.of();
        }
        Map<String, Object> resolved = new HashMap<>();
        for (var entry : params.entrySet()) {
            resolved.put(entry.getKey(), resolveValue(entry.getValue(), contextData));
        }
        return resolved;
    }

    /** 递归解析单个值：String 类型含 ${} 则解析，其他类型原样返回。 */
    private Object resolveValue(Object value, Map<String, Object> contextData) {
        if (value instanceof String str && str.contains("${")) {
            return resolve(str, contextData);
        }
        return value;
    }
}
