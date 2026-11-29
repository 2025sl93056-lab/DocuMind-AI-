package com.documind.extraction.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.web.client.RestClient;

import java.util.Map;

/**
 * Works against any OpenAI-compatible /chat/completions endpoint
 * (Groq, OpenRouter, Together, local Ollama, ...). Chosen when SAP AI Core
 * access is unavailable - vendor independence and demo resilience.
 */
public class OpenAiCompatibleExtractionClient extends AbstractChatExtractionClient {

    public OpenAiCompatibleExtractionClient(AiProperties props, RestClient restClient, ObjectMapper mapper) {
        super(props, restClient, mapper);
    }

    @Override
    protected String endpointUrl() {
        return props.openai().baseUrl() + "/chat/completions";
    }

    @Override
    protected Map<String, String> authHeaders() {
        return Map.of("Authorization", "Bearer " + props.openai().apiKey());
    }
}
