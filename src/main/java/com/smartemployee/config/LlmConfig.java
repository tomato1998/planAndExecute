package com.smartemployee.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Configuration;

/**
 * LLM provider configuration.
 */
@Configuration
public class LlmConfig {

    @Value("${llm.base-url:https://api.deepseek.com}")
    private String baseUrl;

    @Value("${llm.api-key:}")
    private String apiKey;

    @Value("${llm.models.small:deepseek-chat}")
    private String smallModel;

    @Value("${llm.models.medium:deepseek-chat}")
    private String mediumModel;

    @Value("${llm.models.large:deepseek-reasoner}")
    private String largeModel;

    public String getBaseUrl() {
        return baseUrl;
    }

    public String getApiKey() {
        return apiKey;
    }

    public String getSmallModel() {
        return smallModel;
    }

    public String getMediumModel() {
        return mediumModel;
    }

    public String getLargeModel() {
        return largeModel;
    }

    /**
     * Model tier for LLM calls.
     */
    public enum ModelTier {
        SMALL, MEDIUM, LARGE
    }

    /**
     * Get model name by tier.
     */
    public String getModelName(ModelTier tier) {
        return switch (tier) {
            case SMALL -> smallModel;
            case MEDIUM -> mediumModel;
            case LARGE -> largeModel;
        };
    }
}
