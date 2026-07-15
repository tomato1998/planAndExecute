package com.smartemployee.lobster;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for VariableResolver.
 */
class VariableResolverTest {

    private VariableResolver resolver;

    @BeforeEach
    void setUp() {
        ExpressionEvaluator evaluator = new ExpressionEvaluator();
        resolver = new VariableResolver(evaluator);
    }

    @Test
    void shouldReturnPlainTextAsIs() {
        Map<String, Object> context = new HashMap<>();
        Object result = resolver.resolve("plain text", context);
        assertEquals("plain text", result);
    }

    @Test
    void shouldReturnNullForNull() {
        Map<String, Object> context = new HashMap<>();
        Object result = resolver.resolve(null, context);
        assertNull(result);
    }

    @Test
    void shouldResolveSimpleVariable() {
        Map<String, Object> context = new HashMap<>();
        context.put("input", Map.of("month", "March"));

        Object result = resolver.resolve("${input.month}", context);
        assertEquals("March", result);
    }

    @Test
    void shouldBatchResolveParams() {
        Map<String, Object> context = new HashMap<>();
        context.put("input", Map.of("month", "June", "year", "2024"));

        Map<String, Object> params = new HashMap<>();
        params.put("month", "${input.month}");
        params.put("year", "${input.year}");
        params.put("static", "fixed-value");

        Map<String, Object> resolved = resolver.resolveAll(params, context);

        assertEquals("June", resolved.get("month"));
        assertEquals("2024", resolved.get("year"));
        assertEquals("fixed-value", resolved.get("static"));
    }

    @Test
    void shouldHandleEmptyParams() {
        Map<String, Object> context = new HashMap<>();
        Map<String, Object> resolved = resolver.resolveAll(Map.of(), context);
        assertTrue(resolved.isEmpty());
    }

    @Test
    void shouldHandleNullParams() {
        Map<String, Object> context = new HashMap<>();
        Map<String, Object> resolved = resolver.resolveAll(null, context);
        assertTrue(resolved.isEmpty());
    }

    @Test
    void shouldPassThroughNonStringValues() {
        Map<String, Object> context = new HashMap<>();
        context.put("input", Map.of("count", 42));

        Map<String, Object> params = new HashMap<>();
        params.put("count", 42);
        params.put("enabled", true);

        Map<String, Object> resolved = resolver.resolveAll(params, context);
        assertEquals(42, resolved.get("count"));
        assertEquals(true, resolved.get("enabled"));
    }
}
