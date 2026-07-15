package com.smartemployee.gateway;

import com.smartemployee.common.response.ApiResponse;
import com.smartemployee.observability.PanoramaBuilder;
import com.smartemployee.observability.TraceCollector;
import com.smartemployee.security.JwtTokenProvider;
import com.smartemployee.security.UserPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

/**
 * REST gateway - backup entry point alongside gRPC.
 * Provides /api/chat, /api/traces/{id}, and /api/auth endpoints.
 */
@RestController
@RequestMapping("/api")
public class RestGateway {

    private final TraceCollector traceCollector;
    private final PanoramaBuilder panoramaBuilder;
    private final JwtTokenProvider jwtTokenProvider;

    public RestGateway(TraceCollector traceCollector, PanoramaBuilder panoramaBuilder,
                       JwtTokenProvider jwtTokenProvider) {
        this.traceCollector = traceCollector;
        this.panoramaBuilder = panoramaBuilder;
        this.jwtTokenProvider = jwtTokenProvider;
    }

    /**
     * Chat endpoint - processes a user message.
     */
    @PostMapping("/chat")
    public ApiResponse<Map<String, Object>> chat(@RequestBody Map<String, String> request) {
        String traceId = com.smartemployee.observability.TraceContext.newTraceId();
        String message = request.getOrDefault("message", "");
        String sessionId = request.getOrDefault("sessionId", "default");

        // TODO: Route through conversation layer -> intent classification -> agent -> pipeline
        return ApiResponse.ok(Map.of(
                "reply", "Received: " + message,
                "sessionId", sessionId,
                "status", "received"
        ), traceId);
    }

    /**
     * Get trace panorama for a given trace ID.
     */
    @GetMapping("/traces/{traceId}")
    public ApiResponse<Object> getTrace(@PathVariable String traceId) {
        TraceCollector.TraceRecord trace = traceCollector.getTrace(traceId);
        if (trace == null) {
            return ApiResponse.error(
                    com.smartemployee.common.exception.ErrorCode.SESSION_NOT_FOUND,
                    "Trace not found: " + traceId,
                    traceId
            );
        }
        String panorama = panoramaBuilder.buildPanorama(trace);
        return ApiResponse.ok(Map.of(
                "trace", trace,
                "panorama", panorama
        ), traceId);
    }

    /**
     * Auth endpoint - generate JWT token for testing.
     */
    @PostMapping("/auth/token")
    public ApiResponse<Map<String, String>> generateToken(@RequestBody Map<String, String> request) {
        String userId = request.getOrDefault("userId", "test-user");
        String tenantId = request.getOrDefault("tenantId", "default");
        String token = jwtTokenProvider.generateToken(userId, tenantId, List.of("user"));
        return ApiResponse.ok(Map.of("token", token), "auth-" + userId);
    }

    /**
     * Health check endpoint.
     */
    @GetMapping("/health")
    public ApiResponse<Map<String, String>> health() {
        return ApiResponse.ok(Map.of("status", "UP"), "health");
    }
}
