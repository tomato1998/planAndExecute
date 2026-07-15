package com.smartemployee.common;

import com.smartemployee.common.exception.BusinessException;
import com.smartemployee.common.exception.ErrorCode;
import com.smartemployee.common.exception.PipelineException;
import com.smartemployee.common.exception.PluginException;
import com.smartemployee.common.handler.GlobalExceptionHandler;
import com.smartemployee.common.response.ApiResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for GlobalExceptionHandler and error response format.
 */
class ExceptionHandlerTest {

    private GlobalExceptionHandler handler;

    @BeforeEach
    void setUp() {
        handler = new GlobalExceptionHandler();
    }

    @Test
    void shouldHandleBusinessException() {
        BusinessException ex = new BusinessException(
                ErrorCode.PARAM_INVALID, "field 'name' is required", "trace-123");

        ResponseEntity<ApiResponse<Void>> response = handler.handleBusiness(ex);

        assertEquals(400, response.getStatusCode().value());
        assertNotNull(response.getBody());
        assertFalse(response.getBody().success());
        assertEquals(10001, response.getBody().code());
        assertEquals("trace-123", response.getBody().traceId());
        assertNotNull(response.getBody().error());
        assertEquals("field 'name' is required", response.getBody().error().detail());
    }

    @Test
    void shouldHandlePipelineException() {
        PipelineException ex = new PipelineException(
                ErrorCode.PIPELINE_PARSE_ERROR, "Invalid JSON structure", "trace-456");

        ResponseEntity<ApiResponse<Void>> response = handler.handleBusiness(ex);

        assertEquals(400, response.getStatusCode().value());
        assertEquals(20001, response.getBody().code());
    }

    @Test
    void shouldHandlePluginException() {
        PluginException ex = new PluginException(
                ErrorCode.PLUGIN_NOT_FOUND, "crm.sales.query", "trace-789");

        ResponseEntity<ApiResponse<Void>> response = handler.handleBusiness(ex);

        assertEquals(404, response.getStatusCode().value());
        assertEquals(30001, response.getBody().code());
    }

    @Test
    void shouldHandleUnauthorizedException() {
        BusinessException ex = new BusinessException(
                ErrorCode.UNAUTHORIZED, "Invalid token", "trace-auth");

        ResponseEntity<ApiResponse<Void>> response = handler.handleBusiness(ex);

        assertEquals(401, response.getStatusCode().value());
        assertEquals(10002, response.getBody().code());
    }

    @Test
    void shouldHandleUnknownException() {
        Exception ex = new RuntimeException("Unexpected error");

        ResponseEntity<ApiResponse<Void>> response = handler.handleUnknown(ex);

        assertEquals(500, response.getStatusCode().value());
        assertNotNull(response.getBody());
        assertFalse(response.getBody().success());
        assertEquals(10000, response.getBody().code());
    }

    @Test
    void shouldCreateSuccessResponse() {
        ApiResponse<String> response = ApiResponse.ok("test data", "trace-ok");

        assertTrue(response.success());
        assertEquals(0, response.code());
        assertEquals("OK", response.message());
        assertEquals("test data", response.data());
        assertNull(response.error());
    }

    @Test
    void shouldCreateErrorResponse() {
        ApiResponse<Void> response = ApiResponse.error(
                ErrorCode.INTERNAL_ERROR, "something broke", "trace-err");

        assertFalse(response.success());
        assertEquals(10000, response.code());
        assertNotNull(response.error());
    }
}
