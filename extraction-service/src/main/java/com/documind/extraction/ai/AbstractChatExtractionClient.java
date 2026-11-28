package com.documind.extraction.ai;

import com.documind.extraction.ai.dto.ExtractedField;
import com.documind.extraction.ai.dto.ExtractionOutcome;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Shared logic for OpenAI-style chat completion providers (SAP AI Core GenAI hub
 * and any OpenAI-compatible endpoint). Subclasses supply the endpoint URL and
 * the auth headers; everything else (prompt, retry, parsing) is common.
 */
public abstract class AbstractChatExtractionClient implements AiExtractionClient {

    private static final int MAX_CHARS = 6000;

    protected final AiProperties props;
    protected final RestClient restClient;
    protected final ObjectMapper mapper;

    protected AbstractChatExtractionClient(AiProperties props, RestClient restClient, ObjectMapper mapper) {
        this.props = props;
        this.restClient = restClient;
        this.mapper = mapper;
    }

    protected abstract String endpointUrl();

    protected abstract Map<String, String> authHeaders();

    @Override
    public ExtractionOutcome extract(String documentId, String filename, String contentType, byte[] content) {
        String text = new String(content == null ? new byte[0] : content, StandardCharsets.UTF_8);
        if (text.length() > MAX_CHARS) {
            text = text.substring(0, MAX_CHARS);
        }
        final String body = buildChatBody(filename, contentType, text);
        return Retrier.withRetry(props.retry().maxAttempts(), props.retry().backoffMs(), () -> {
            String resp = restClient.post()
                    .uri(endpointUrl())
                    .headers(h -> authHeaders().forEach(h::add))
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(body)
                    .retrieve()
                    .body(String.class);
            return parse(resp);
        });
    }

    protected String buildChatBody(String filename, String contentType, String text) {
        try {
            Map<String, Object> system = Map.of(
                    "role", "system",
                    "content", "You are a document field extraction engine. Return ONLY compact JSON of the form "
                            + "{\"fields\":[{\"name\":\"...\",\"value\":\"...\",\"confidence\":0.0}],\"confidence\":0.0}. No prose.");
            Map<String, Object> user = Map.of(
                    "role", "user",
                    "content", "Extract the key business fields from this document.\nFilename: " + filename
                            + "\nContentType: " + contentType + "\nContent:\n" + text);
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("model", props.model());
            payload.put("messages", List.of(system, user));
            payload.put("temperature", 0);
            return mapper.writeValueAsString(payload);
        } catch (Exception e) {
            throw new RuntimeException("Could not build chat request: " + e.getMessage(), e);
        }
    }

    protected ExtractionOutcome parse(String responseBody) {
        try {
            JsonNode root = mapper.readTree(responseBody);
            JsonNode contentNode = root.path("choices").path(0).path("message").path("content");
            String content = contentNode.isMissingNode() ? responseBody : contentNode.asText();

            JsonNode parsed;
            try {
                parsed = mapper.readTree(content);
            } catch (Exception notJson) {
                return new ExtractionOutcome(
                        List.of(new ExtractedField("raw", content, 0.5)), 0.5, props.model());
            }

            List<ExtractedField> fields = new ArrayList<>();
            JsonNode arr = parsed.path("fields");
            if (arr.isArray()) {
                for (JsonNode f : arr) {
                    fields.add(new ExtractedField(
                            f.path("name").asText(""),
                            f.path("value").asText(""),
                            f.path("confidence").asDouble(0.0)));
                }
            } else {
                parsed.fields().forEachRemaining(e ->
                        fields.add(new ExtractedField(e.getKey(), e.getValue().asText(""), 0.8)));
            }
            double confidence = parsed.path("confidence").asDouble(0.8);
            return new ExtractionOutcome(fields, confidence, props.model());
        } catch (Exception e) {
            throw new RuntimeException("Failed to parse AI response: " + e.getMessage(), e);
        }
    }
}
