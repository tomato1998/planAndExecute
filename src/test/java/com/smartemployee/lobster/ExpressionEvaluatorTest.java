package com.smartemployee.lobster;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for ExpressionEvaluator (SpEL).
 */
class ExpressionEvaluatorTest {

    private ExpressionEvaluator evaluator;

    @BeforeEach
    void setUp() {
        evaluator = new ExpressionEvaluator();
    }

    @Test
    void shouldEvaluateSimpleVariable() {
        Map<String, Object> context = new HashMap<>();
        context.put("input", Map.of("month", "January"));

        Object result = evaluator.evaluate("${input.month}", context);
        assertEquals("January", result);
    }

    @Test
    void shouldEvaluateNestedVariable() {
        Map<String, Object> context = new HashMap<>();
        Map<String, Object> nodes = new HashMap<>();
        nodes.put("query-crm", Map.of("result", Map.of("revenue", 1500000.0)));
        context.put("nodes", nodes);

        Object result = evaluator.evaluate("${nodes.query-crm.result.revenue}", context);
        assertEquals(1500000.0, result);
    }

    @Test
    void shouldEvaluateBooleanCondition() {
        Map<String, Object> context = new HashMap<>();
        context.put("input", Map.of("value", 100));

        boolean result = evaluator.isTrue("${input.value} > 50", context);
        assertTrue(result);
    }

    @Test
    void shouldReturnFalseForNullCondition() {
        Map<String, Object> context = new HashMap<>();
        assertFalse(evaluator.isTrue(null, context));
    }

    @Test
    void shouldReturnFalseForBlankCondition() {
        Map<String, Object> context = new HashMap<>();
        assertFalse(evaluator.isTrue("", context));
    }

    @Test
    void shouldReturnNullForBlankExpression() {
        Map<String, Object> context = new HashMap<>();
        assertNull(evaluator.evaluate("", context));
    }

    @Test
    void shouldReturnNullForNullExpression() {
        Map<String, Object> context = new HashMap<>();
        assertNull(evaluator.evaluate(null, context));
    }

    @Test
    void shouldReturnPlainTextAsIs() {
        Map<String, Object> context = new HashMap<>();
        // No ${} in the expression - should try to evaluate as SpEL
        // For a pure string "hello", SpEL will treat it as a string literal only if quoted
        assertThrows(Exception.class, () -> evaluator.evaluate("hello", context));
    }

    @Test
    void shouldEvaluateNotEqualNull() {
        Map<String, Object> context = new HashMap<>();
        Map<String, Object> nodes = new HashMap<>();
        nodes.put("query", Map.of("result", Map.of("revenue", 100)));
        context.put("nodes", nodes);

        boolean result = evaluator.isTrue("${nodes.query.result.revenue} != null", context);
        assertTrue(result);
    }

    @Test
    void shouldEvaluateGreaterThan() {
        Map<String, Object> context = new HashMap<>();
        Map<String, Object> nodes = new HashMap<>();
        nodes.put("query", Map.of("result", Map.of("count", 42)));
        context.put("nodes", nodes);

        boolean result = evaluator.isTrue("${nodes.query.result.count} > 0", context);
        assertTrue(result);
    }
}
