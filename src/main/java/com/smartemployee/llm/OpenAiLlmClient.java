package com.smartemployee.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartemployee.common.exception.ErrorCode;
import com.smartemployee.common.exception.LlmException;
import com.smartemployee.config.LlmConfig;
import com.smartemployee.observability.TraceContext;
import io.github.resilience4j.circuitbreaker.CircuitBreaker;
import io.github.resilience4j.ratelimiter.RateLimiter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.stereotype.Component;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Stream;

/**
 * DeepSeek 大模型客户端，兼容 OpenAI API 格式。
 * <p>
 * 核心能力：
 * <ul>
 *   <li><b>非流式调用</b>：completeAsync - 同步等待完整响应</li>
 *   <li><b>流式调用</b>：streamAsync - SSE 逐 token 输出</li>
 *   <li><b>多消息调用</b>：支持 system/user/assistant 角色消息</li>
 *   <li><b>熔断器</b>：Resilience4j CircuitBreaker 保护</li>
 *   <li><b>限流器</b>：Resilience4j RateLimiter 控制请求频率</li>
 * </ul>
 */
@Component
public class OpenAiLlmClient implements LlmClient {

    private static final Logger log = LoggerFactory.getLogger(OpenAiLlmClient.class);

    private final ExecutorService llmPool;
    private final CircuitBreaker circuitBreaker;
    private final RateLimiter rateLimiter;
    private final LlmConfig llmConfig;
    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;

    public OpenAiLlmClient(
            @Qualifier("llmExecutorPool") ExecutorService llmPool,
            CircuitBreaker llmCircuitBreaker,
            RateLimiter llmRateLimiter,
            LlmConfig llmConfig,
            ObjectMapper objectMapper) {
        this.llmPool = llmPool;
        this.circuitBreaker = llmCircuitBreaker;
        this.rateLimiter = llmRateLimiter;
        this.llmConfig = llmConfig;
        this.objectMapper = objectMapper;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    // ===== 非流式调用（单条 user 消息） =====

    @Override
    public CompletableFuture<LlmResponse> completeAsync(String prompt, LlmConfig.ModelTier tier) {
        List<Map<String, String>> messages = List.of(
                Map.of("role", "user", "content", prompt));
        return completeAsync(messages, tier);
    }

    // ===== 非流式调用（多消息格式） =====

    @Override
    public CompletableFuture<LlmResponse> completeAsync(List<Map<String, String>> messages, LlmConfig.ModelTier tier) {
        return CompletableFuture.supplyAsync(() -> {
            RateLimiter.waitForPermission(rateLimiter);
            Supplier<LlmResponse> decoratedSupplier = CircuitBreaker.decorateSupplier(
                    circuitBreaker, () -> callLlmApi(messages, tier, false, null));
            return decoratedSupplier.get();
        }, llmPool);
    }

    // ===== 流式调用（SSE 逐 token） =====

    @Override
    public CompletableFuture<LlmResponse> streamAsync(String prompt, LlmConfig.ModelTier tier, Consumer<String> onToken) {
        List<Map<String, String>> messages = List.of(
                Map.of("role", "user", "content", prompt));
        return CompletableFuture.supplyAsync(() -> {
            RateLimiter.waitForPermission(rateLimiter);
            Supplier<LlmResponse> decoratedSupplier = CircuitBreaker.decorateSupplier(
                    circuitBreaker, () -> callLlmApi(messages, tier, true, onToken));
            return decoratedSupplier.get();
        }, llmPool);
    }

    // ===== 核心 HTTP 调用（统一入口） =====

    /**
     * 统一的 LLM API 调用方法，支持流式和非流式两种模式。
     *
     * @param messages 消息列表（role + content）
     * @param tier     模型等级
     * @param stream   是否使用 SSE 流式模式
     * @param onToken  流式模式的 token 回调（非流式时传 null）
     */
    private LlmResponse callLlmApi(List<Map<String, String>> messages,
                                    LlmConfig.ModelTier tier,
                                    boolean stream,
                                    Consumer<String> onToken) {
        long startTime = System.currentTimeMillis();
        String model = llmConfig.getModelName(tier);
        String baseUrl = llmConfig.getBaseUrl();
        String apiKey = llmConfig.getApiKey();

        log.info("Calling DeepSeek API: model={}, stream={}, messages={}, promptLength={}",
                model, stream, messages.size(),
                messages.stream().mapToInt(m -> m.getOrDefault("content", "").length()).sum());

        try {
            // 构建请求体
            Map<String, Object> body = buildRequestBody(model, messages, stream, tier);
            String requestBody = objectMapper.writeValueAsString(body);
            log.debug("Request body: {}", requestBody);

            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(baseUrl + "/chat/completions"))
                    .header("Authorization", "Bearer " + apiKey)
                    .header("Content-Type", "application/json")
                    .timeout(Duration.ofSeconds(120))
                    .POST(HttpRequest.BodyPublishers.ofString(requestBody))
                    .build();

            // 流式模式：逐行读取 SSE 事件
            if (stream) {
                return handleStreamingResponse(request, model, startTime, onToken);
            }
            // 非流式模式：一次性读取完整响应
            return handleNonStreamingResponse(request, model, startTime);

        } catch (LlmException e) {
            throw e;
        } catch (Exception e) {
            long latencyMs = System.currentTimeMillis() - startTime;
            log.error("DeepSeek API call failed: model={}, latency={}ms", model, latencyMs, e);
            throw new LlmException(ErrorCode.LLM_CALL_FAILED,
                    "API call failed: " + e.getMessage(), TraceContext.currentTraceId(), e);
        }
    }

    // ===== 构建请求体 =====

    private Map<String, Object> buildRequestBody(String model,
                                                   List<Map<String, String>> messages,
                                                   boolean stream,
                                                   LlmConfig.ModelTier tier) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", model);
        body.put("messages", messages);
        body.put("temperature", tier == LlmConfig.ModelTier.SMALL ? 0.3 : 0.7);
        body.put("max_tokens", tier == LlmConfig.ModelTier.LARGE ? 8192 : 4096);
        body.put("stream", stream);
        if (stream) {
            // 请求流式响应中包含 usage 统计
            body.put("stream_options", Map.of("include_usage", true));
        }
        return body;
    }

    // ===== 非流式响应处理 =====

    private LlmResponse handleNonStreamingResponse(HttpRequest request, String model, long startTime) throws Exception {
        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() != 200) {
            log.error("DeepSeek API error: status={}, body={}", response.statusCode(), response.body());
            throw new LlmException(ErrorCode.LLM_CALL_FAILED,
                    "DeepSeek API returned " + response.statusCode() + ": " + response.body(),
                    TraceContext.currentTraceId());
        }

        JsonNode responseJson = objectMapper.readTree(response.body());
        String content = responseJson.path("choices").path(0).path("message").path("content").asText("");
        String responseModel = responseJson.path("model").asText(model);
        int promptTokens = responseJson.path("usage").path("prompt_tokens").asInt(0);
        int completionTokens = responseJson.path("usage").path("completion_tokens").asInt(0);
        long latencyMs = System.currentTimeMillis() - startTime;

        log.debug("DeepSeek response: model={}, tokens={}/{}, latency={}ms",
                responseModel, promptTokens, completionTokens, latencyMs);

        return new LlmResponse(content, responseModel, promptTokens, completionTokens, latencyMs);
    }

    // ===== 流式 SSE 响应处理 =====

    /**
     * 处理 SSE 流式响应。
     * <p>
     * DeepSeek SSE 格式（标准 OpenAI 兼容）：
     * <pre>
     * data: {"choices":[{"delta":{"content":"你"},"finish_reason":null}]}
     * data: {"choices":[{"delta":{"content":"好"},"finish_reason":null}]}
     * data: {"choices":[{"delta":{},"finish_reason":"stop"}]}
     * data: [DONE]
     * </pre>
     */
    private LlmResponse handleStreamingResponse(HttpRequest request, String model,
                                                  long startTime, Consumer<String> onToken) throws Exception {
        HttpResponse<Stream<String>> response = httpClient.send(request, HttpResponse.BodyHandlers.ofLines());

        if (response.statusCode() != 200) {
            // 错误响应也要关闭流
            String errorBody;
            try (Stream<String> body = response.body()) {
                errorBody = String.join("\n", body.toList());
            }
            log.error("DeepSeek streaming API error: status={}, body={}", response.statusCode(), errorBody);
            throw new LlmException(ErrorCode.LLM_CALL_FAILED,
                    "DeepSeek streaming API returned " + response.statusCode(),
                    TraceContext.currentTraceId());
        }

        StringBuilder fullContent = new StringBuilder();
        int[] promptTokens = {0};
        int[] completionTokens = {0};

        // 逐行处理 SSE 事件（必须在 try-with-resources 中消费 Stream，否则 HTTP 连接不释放）
        try (Stream<String> lines = response.body()) {
            lines.filter(line -> line.startsWith("data: "))
                 .map(line -> line.substring(6).trim())
                 .takeWhile(data -> !"[DONE]".equals(data))
                 .forEach(data -> {
                     try {
                         JsonNode chunk = objectMapper.readTree(data);

                         // 提取增量内容 delta.content
                         String delta = chunk.path("choices").path(0)
                                 .path("delta").path("content").asText("");
                         if (!delta.isEmpty()) {
                             fullContent.append(delta);
                             if (onToken != null) {
                                 onToken.accept(delta);
                             }
                         }

                         // 提取 usage 统计（在最后一个 chunk 中）
                         JsonNode usage = chunk.get("usage");
                         if (usage != null) {
                             promptTokens[0] = usage.path("prompt_tokens").asInt(0);
                             completionTokens[0] = usage.path("completion_tokens").asInt(0);
                         }
                     } catch (Exception e) {
                         log.warn("Failed to parse SSE chunk: {}", data, e);
                     }
                 });
        }

        long latencyMs = System.currentTimeMillis() - startTime;
        log.debug("DeepSeek streaming response: model={}, tokens={}/{}, latency={}ms, contentLength={}",
                model, promptTokens[0], completionTokens[0], latencyMs, fullContent.length());

        return new LlmResponse(fullContent.toString(), model,
                promptTokens[0], completionTokens[0], latencyMs);
    }
}
