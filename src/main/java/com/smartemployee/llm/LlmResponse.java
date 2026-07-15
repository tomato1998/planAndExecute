package com.smartemployee.llm;

/**
 * LLM response model.
 */
public record LlmResponse(
        String content,
        String model,
        int promptTokens,
        int completionTokens,
        long latencyMs
) {
    public int totalTokens() {
        return promptTokens + completionTokens;
    }
}
