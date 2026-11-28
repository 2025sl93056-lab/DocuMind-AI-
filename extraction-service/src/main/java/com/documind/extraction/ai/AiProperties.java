package com.documind.extraction.ai;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "ai")
public record AiProperties(
        String provider,
        boolean mock,
        String model,
        Timeout timeout,
        Retry retry,
        OpenAi openai,
        AiCore aicore
) {
    public record Timeout(int connectMs, int readMs) {}
    public record Retry(int maxAttempts, int backoffMs) {}
    public record OpenAi(String baseUrl, String apiKey) {}
    public record AiCore(String authUrl, String clientId, String clientSecret,
                         String baseUrl, String resourceGroup, String deploymentId) {}
}
