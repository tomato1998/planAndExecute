package com.smartemployee.llm;

import com.smartemployee.config.LlmConfig;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;

/**
 * LLM 客户端接口，定义与大模型交互的统一方法。
 */
public interface LlmClient {

    /**
     * 异步调用 LLM（单条用户消息）。
     *
     * @param prompt 用户提示词
     * @param tier   模型等级
     * @return 异步 LLM 响应
     */
    CompletableFuture<LlmResponse> completeAsync(String prompt, LlmConfig.ModelTier tier);

    /**
     * 异步调用 LLM（多消息格式，支持 system/user/assistant 角色）。
     * 主要用于 THINK 节点等需要 system message 约束 LLM 输出格式的场景。
     *
     * @param messages 消息列表，每条包含 role 和 content
     * @param tier     模型等级
     * @return 异步 LLM 响应
     */
    CompletableFuture<LlmResponse> completeAsync(List<Map<String, String>> messages, LlmConfig.ModelTier tier);

    /**
     * 流式调用 LLM（SSE），逐 token 通过回调返回。
     * 适用于需要实时输出给前端的场景（如聊天、调试预览）。
     *
     * @param prompt  用户提示词
     * @param tier    模型等级
     * @param onToken 每收到一个 token 时回调（参数为增量文本片段）
     * @return 异步 LLM 响应（完整内容 + token 统计）
     */
    CompletableFuture<LlmResponse> streamAsync(String prompt, LlmConfig.ModelTier tier, Consumer<String> onToken);
}
