package com.smartemployee.llm;

import com.smartemployee.config.LlmConfig;

/**
 * LLM request model.
 */
public record LlmRequest(
        String prompt,
        LlmConfig.ModelTier tier,
        double temperature,
        int maxTokens
) {
    public static LlmRequest of(String prompt, LlmConfig.ModelTier tier) {
        return new LlmRequest(prompt, tier, 0.7, 4096);
    }

    public static LlmRequest of(String prompt, LlmConfig.ModelTier tier, double temperature, int maxTokens) {
        return new LlmRequest(prompt, tier, temperature, maxTokens);
    }
}
