package com.smartemployee.lobster;

import com.smartemployee.common.exception.ErrorCode;
import com.smartemployee.common.exception.PipelineException;
import com.smartemployee.observability.TraceContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.expression.Expression;
import org.springframework.expression.ExpressionParser;
import org.springframework.expression.spel.standard.SpelExpressionParser;
import org.springframework.expression.spel.support.StandardEvaluationContext;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 表达式求值器，基于 Spring Expression Language (SpEL)。
 * <p>
 * 是 Lobster 流水线的数据流转核心，负责两类表达式求值：
 * <ol>
 *   <li><b>变量插值</b>：解析 {@code ${nodes.step1.result.table}} 等占位符，
 *       从 contextData 中提取前序节点的输出，用于参数传递和数据引用</li>
 *   <li><b>布尔条件求值</b>：解析 {@code ${input.vip} == true} 等条件表达式，
 *       用于 CONDITION 节点的分支判定</li>
 * </ol>
 * <p>
 * 变量解析策略（两级回退）：
 * <ol>
 *   <li>直接路径解析：按 dot/bracket 分段遍历 contextData Map 取值（快速路径）</li>
 *   <li>SpEL 转换：将 {@code ${xxx}} 转为 SpEL 变量 {@code #_v0}，交由 SpEL 引擎求值（复杂表达式回退）</li>
 * </ol>
 * <p>
 * 安全性：使用受限的 StandardEvaluationContext，禁止调用 Java 方法和执行代码。
 */
@Component
public class ExpressionEvaluator {

    private static final Logger log = LoggerFactory.getLogger(ExpressionEvaluator.class);
    /** 匹配 ${xxx} 占位符的正则模式，用于识别变量引用 */
    private static final Pattern VARIABLE_PATTERN = Pattern.compile("\\$\\{([^}]+)}");

    /**
     * SpEL 运算符和关键字（用于区分文本模板和 SpEL 表达式）。
     * 如果 ${} 之外的文本只包含这些内容，则认为是纯 SpEL 表达式而非文本模板。
     */
    private static final Pattern SPEL_ONLY_PATTERN = Pattern.compile(
            "^[\\s!=<>&|+\\-*/%?:'\",.()\\[\\]#\\w]+$");

    /** SpEL 表达式解析器（线程安全单例） */
    private final ExpressionParser spelParser = new SpelExpressionParser();

    /**
     * 表达式求值（支持变量插值 + SpEL 表达式）。
     * <p>
     * 解析流程：
     * 1. 快速路径：如果是纯 {@code ${xxx}} 单变量引用，直接通过 resolvePath 从 contextData 取值
     * 2. 混合模式：对表达式中每个 {@code ${}} 变量预解析，替换为 SpEL 变量 #_v0, #_v1...
     * 3. 回退模式：预解析失败的路径，转为 SpEL 语法 #nodes['xxx'].result
     *
     * @param expression  表达式字符串（可包含多个 ${} 占位符）
     * @param contextData 执行上下文（包含 input、nodes.xxx.result 等）
     * @return 求值结果（可能是 String、Map、List、Boolean 等任意类型）
     */
    public Object evaluate(String expression, Map<String, Object> contextData) {
        if (expression == null || expression.isBlank()) {
            return null;
        }

        // 快速路径：纯单变量引用（如 "${input.month}"），直接从 contextData 取值
        Matcher simpleMatcher = VARIABLE_PATTERN.matcher(expression);
        if (simpleMatcher.matches()) {
            String path = simpleMatcher.group(1);
            Object resolved = resolvePath(path, contextData);
            if (resolved != null) {
                return resolved;
            }
        }

        // 混合模式：对表达式中每个 ${} 变量预解析，替换为 SpEL 变量
        StandardEvaluationContext evalContext = new StandardEvaluationContext();
        String spelExpr = expression;
        int varIndex = 0;

        // 对每个 ${} 变量尝试直接路径解析，解析成功则注册为 SpEL 变量
        StringBuilder sb = new StringBuilder();
        int lastEnd = 0;
        boolean allResolved = true;
        boolean hasVariables = false;
        boolean hasLiteralText = false;

        Matcher preResolveMatcher = VARIABLE_PATTERN.matcher(expression);
        while (preResolveMatcher.find()) {
            hasVariables = true;
            String path = preResolveMatcher.group(1);
            Object resolved = resolvePath(path, contextData);
            sb.append(expression, lastEnd, preResolveMatcher.start());
            String literalBetween = expression.substring(lastEnd, preResolveMatcher.start());
            if (!literalBetween.isBlank() && !SPEL_ONLY_PATTERN.matcher(literalBetween).matches()) {
                hasLiteralText = true; // ${} 之间有非 SpEL 的字面文本（如中文）
            }

            if (resolved != null) {
                String varName = "_v" + varIndex;
                evalContext.setVariable(varName, resolved);
                sb.append("#").append(varName);
                varIndex++;
            } else {
                // Fall back to SpEL conversion for unresolved paths
                sb.append(convertPathToSpel(path));
                allResolved = false;
            }
            lastEnd = preResolveMatcher.end();
        }
        sb.append(expression.substring(lastEnd));
        String trailingText = expression.substring(lastEnd);
        if (!trailingText.isBlank() && !SPEL_ONLY_PATTERN.matcher(trailingText).matches()) {
            hasLiteralText = true; // 最后一个 ${} 之后有非 SpEL 的字面文本
        }
        spelExpr = sb.toString();

        // 快速路径：所有变量都预解析成功，且表达式是文本模板（含非 ${} 的字面文本，
        // 如中文 prompt），直接做字符串拼接返回，避免 SpEL 引擎因中文/特殊字符报错（EL1082E）
        if (allResolved && hasVariables && hasLiteralText) {
            // 将 #_v0, #_v1 等占位符替换为实际值的字符串表示
            String templateResult = spelExpr;
            for (int v = varIndex - 1; v >= 0; v--) {
                Object val = evalContext.lookupVariable("_v" + v);
                String replacement = val != null ? val.toString() : "";
                templateResult = templateResult.replace("#_v" + v, replacement);
            }
            return templateResult;
        }

        // 如果有变量预解析失败，将整个 contextData 注册为 SpEL 变量作为回退
        if (!allResolved) {
            evalContext.setVariable("input", contextData.get("input"));
            evalContext.setVariable("nodes", contextData.get("nodes"));
        }

        try {
            Expression expr = spelParser.parseExpression(spelExpr);
            return expr.getValue(evalContext);
        } catch (Exception e) {
            throw new PipelineException(
                    ErrorCode.PIPELINE_EXPRESSION_ERROR,
                    "Expression evaluation failed: " + expression + ", error: " + e.getMessage(),
                    TraceContext.currentTraceId(), e
            );
        }
    }

    /**
     * 条件表达式求值，返回布尔结果。
     * 用于 CONDITION 节点的分支判定。
     * 支持："${input.vip} == true"、"${nodes.check.result} != null" 等表达式。
     */
    public boolean isTrue(String condition, Map<String, Object> contextData) {
        if (condition == null || condition.isBlank()) {
            return false;
        }
        Object result = evaluate(condition, contextData);
        if (result instanceof Boolean b) return b;
        if (result == null) return false;
        return Boolean.parseBoolean(result.toString());
    }

    /**
     * 将 ${xxx} 格式转换为 SpEL 语法。
     * 例如 "${nodes.query-crm.result.revenue} != null"
     * 转为 "#nodes['query-crm']['result']['revenue'] != null"
     * 用于 SpEL 回退路径。
     */
    private String convertToSpel(String expression) {
        Matcher matcher = VARIABLE_PATTERN.matcher(expression);
        StringBuilder sb = new StringBuilder();
        int lastEnd = 0;

        while (matcher.find()) {
            sb.append(expression, lastEnd, matcher.start());
            String path = matcher.group(1);
            sb.append(convertPathToSpel(path));
            lastEnd = matcher.end();
        }
        sb.append(expression.substring(lastEnd));
        return sb.toString();
    }

    /**
     * 将路径转换为 SpEL 变量引用。
     * 例如 "nodes.query-crm.result" → "#nodes['query-crm']['result']"
     * 使用 parsePathSegments 处理混合 dot/bracket 记法。
     */
    private String convertPathToSpel(String path) {
        List<String> segments = parsePathSegments(path);
        if (segments.isEmpty()) return "";
        StringBuilder sb = new StringBuilder("#");
        sb.append(segments.get(0));
        for (int i = 1; i < segments.size(); i++) {
            sb.append("['").append(segments.get(i)).append("']");
        }
        return sb.toString();
    }

    /**
     * 直接路径解析：按 dot/bracket 分段遍历 contextData Map 取值。
     * 例如 "nodes.step1.result.data" 会依次取 contextData → "nodes" → "step1" → "result" → "data"。
     *
     * @param path        变量路径
     * @param contextData 上下文数据总线
     * @return 解析到的值，路径不存在则返回 null
     */
    @SuppressWarnings("unchecked")
    private Object resolvePath(String path, Map<String, Object> contextData) {
        List<String> segments = parsePathSegments(path);
        Object current = contextData;
        for (String segment : segments) {
            if (current instanceof Map<?, ?> map) {
                current = map.get(segment);
            } else {
                return null;
            }
        }
        return current;
    }

    /**
     * 解析路径字符串为分段列表。
     * 同时支持 dot 记法和 bracket 记法：
     * - "nodes.step1.result" → ["nodes", "step1", "result"]
     * - "nodes.parallel1.result['query-sales']" → ["nodes", "parallel1", "result", "query-sales"]
     * - "nodes['step1']['result']" → ["nodes", "step1", "result"]
     */
    private List<String> parsePathSegments(String path) {
        List<String> segments = new ArrayList<>();
        int i = 0;
        int len = path.length();
        StringBuilder current = new StringBuilder();

        while (i < len) {
            char c = path.charAt(i);
            if (c == '[') {
                // Save any accumulated identifier
                if (!current.isEmpty()) {
                    segments.add(current.toString());
                    current.setLength(0);
                }
                i++; // skip [
                // Check for quoted key
                if (i < len && (path.charAt(i) == '\'' || path.charAt(i) == '"')) {
                    char quote = path.charAt(i);
                    i++; // skip opening quote
                    while (i < len && path.charAt(i) != quote) {
                        current.append(path.charAt(i));
                        i++;
                    }
                    if (i < len) i++; // skip closing quote
                } else {
                    // Unquoted bracket: [key]
                    while (i < len && path.charAt(i) != ']') {
                        current.append(path.charAt(i));
                        i++;
                    }
                }
                if (i < len) i++; // skip ]
                if (!current.isEmpty()) {
                    segments.add(current.toString());
                    current.setLength(0);
                }
            } else if (c == '.') {
                if (!current.isEmpty()) {
                    segments.add(current.toString());
                    current.setLength(0);
                }
                i++; // skip dot
            } else {
                current.append(c);
                i++;
            }
        }
        if (!current.isEmpty()) {
            segments.add(current.toString());
        }
        return segments;
    }
}
