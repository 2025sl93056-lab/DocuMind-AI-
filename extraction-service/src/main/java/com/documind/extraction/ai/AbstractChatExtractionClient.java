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
                    "content", "You are an invoice field extraction engine. Return ONLY a raw JSON object "
                            + "(no markdown, no code fences, no prose) of the exact form "
                            + "{\"fields\":[{\"name\":\"...\",\"value\":\"...\",\"confidence\":0.0}],\"confidence\":0.0}. "
                            + "Use these EXACT field names, which the downstream validator requires: "
                            + "vendor, invoiceNumber, amount, currency, invoiceDate. "
                            + "'amount' must be the numeric grand total as a plain number "
                            + "(no currency symbol, no thousands separators).");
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
            content = stripCodeFences(content);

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
                            canonicalFieldName(f.path("name").asText("")),
                            f.path("value").asText(""),
                            f.path("confidence").asDouble(0.0)));
                }
            } else {
                parsed.fields().forEachRemaining(e ->
                        fields.add(new ExtractedField(canonicalFieldName(e.getKey()), e.getValue().asText(""), 0.8)));
            }
            double confidence = parsed.path("confidence").asDouble(0.8);
            return new ExtractionOutcome(fields, confidence, props.model());
        } catch (Exception e) {
            throw new RuntimeException("Failed to parse AI response: " + e.getMessage(), e);
        }
    }

    /**
     * Some models wrap JSON in a ```json ... ``` markdown fence despite instructions.
     * Strip a leading/trailing fence so the content parses as JSON.
     */
    protected static String stripCodeFences(String content) {
        if (content == null) {
            return "";
        }
        String s = content.trim();
        if (s.startsWith("```")) {
            int firstNl = s.indexOf('\n');
            if (firstNl >= 0) {
                s = s.substring(firstNl + 1); // drop ``` or ```json line
            }
            if (s.endsWith("```")) {
                s = s.substring(0, s.length() - 3);
            }
        }
        return s.trim();
    }

    /**
     * Map a model-returned field name onto the canonical key the validator requires.
     * Real LLMs vary casing and wording run-to-run (e.g. "Vendor", "TotalDue",
     * "invoice_no"), so we normalise here — the service's job is to emit a stable
     * contract regardless of provider quirks. Unknown names are passed through unchanged.
     */
    protected static String canonicalFieldName(String raw) {
        if (raw == null) {
            return "";
        }
        String k = raw.toLowerCase().replaceAll("[^a-z0-9]", "");
        switch (k) {
            case "vendor": case "vendorname": case "supplier": case "seller":
            case "company": case "companyname": case "billedby": case "from":
                return "vendor";
            case "invoicenumber": case "invoiceno": case "invoicenum": case "invoice":
            case "invoiceid": case "number": case "billnumber":
                return "invoiceNumber";
            case "amount": case "total": case "totaldue": case "totalamount":
            case "grandtotal": case "amountdue": case "invoicetotal": case "balancedue":
            case "totalamountdue": case "duetotal":
                return "amount";
            case "currency": case "curr":
                return "currency";
            case "invoicedate": case "date": case "issuedate": case "billdate":
                return "invoiceDate";
            default:
                return raw;
        }
    }
}
