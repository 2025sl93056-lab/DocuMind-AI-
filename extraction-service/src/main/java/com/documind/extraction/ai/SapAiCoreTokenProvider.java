package com.documind.extraction.ai;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;

/** OAuth2 client-credentials token provider for SAP AI Core, with simple caching. */
public class SapAiCoreTokenProvider {

    private final AiProperties props;
    private final RestClient restClient;
    private final ObjectMapper mapper;

    private volatile String token;
    private volatile Instant expiresAt = Instant.EPOCH;

    public SapAiCoreTokenProvider(AiProperties props, RestClient restClient, ObjectMapper mapper) {
        this.props = props;
        this.restClient = restClient;
        this.mapper = mapper;
    }

    public synchronized String getToken() {
        if (token != null && Instant.now().isBefore(expiresAt.minusSeconds(30))) {
            return token;
        }
        AiProperties.AiCore ac = props.aicore();
        String basic = Base64.getEncoder().encodeToString(
                (ac.clientId() + ":" + ac.clientSecret()).getBytes(StandardCharsets.UTF_8));
        try {
            String resp = restClient.post()
                    .uri(ac.authUrl())
                    .header("Authorization", "Basic " + basic)
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .body("grant_type=client_credentials")
                    .retrieve()
                    .body(String.class);
            JsonNode node = mapper.readTree(resp);
            token = node.path("access_token").asText();
            long ttl = node.path("expires_in").asLong(3600);
            expiresAt = Instant.now().plusSeconds(ttl);
            return token;
        } catch (Exception e) {
            throw new RuntimeException("SAP AI Core token request failed: " + e.getMessage(), e);
        }
    }
}
