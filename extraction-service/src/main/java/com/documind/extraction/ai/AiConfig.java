package com.documind.extraction.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.time.Duration;

/**
 * Selects the active AI provider from configuration. ai.mock=true (default) or
 * ai.provider=mock yields the canned client; otherwise aicore / openai-compatible.
 */
@Configuration
@EnableConfigurationProperties(AiProperties.class)
public class AiConfig {

    @Bean
    public AiExtractionClient aiExtractionClient(AiProperties props, ObjectMapper mapper) {
        String provider = props.provider() == null ? "mock" : props.provider().toLowerCase();
        if (props.mock() || "mock".equals(provider)) {
            return new MockAiExtractionClient(props);
        }
        RestClient restClient = buildRestClient(props);
        return switch (provider) {
            case "aicore" -> new SapAiCoreExtractionClient(
                    props, restClient, mapper, new SapAiCoreTokenProvider(props, restClient, mapper));
            case "openai-compatible", "openai" -> new OpenAiCompatibleExtractionClient(props, restClient, mapper);
            default -> new MockAiExtractionClient(props);
        };
    }

    private RestClient buildRestClient(AiProperties props) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(props.timeout().connectMs()));
        factory.setReadTimeout(Duration.ofMillis(props.timeout().readMs()));
        return RestClient.builder().requestFactory(factory).build();
    }
}
