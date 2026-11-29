package com.documind.extraction.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.web.client.RestClient;

import java.util.Map;

/**
 * SAP AI Core provider. Obtains an OAuth2 token, then calls the deployed model's
 * OpenAI-style chat inference endpoint with the AI-Resource-Group header.
 * NOTE: the inference path can vary by deployed model - adjust endpointUrl() to
 * match your deployment if needed.
 */
public class SapAiCoreExtractionClient extends AbstractChatExtractionClient {

    private final SapAiCoreTokenProvider tokenProvider;

    public SapAiCoreExtractionClient(AiProperties props, RestClient restClient, ObjectMapper mapper,
                                     SapAiCoreTokenProvider tokenProvider) {
        super(props, restClient, mapper);
        this.tokenProvider = tokenProvider;
    }

    @Override
    protected String endpointUrl() {
        AiProperties.AiCore ac = props.aicore();
        return ac.baseUrl() + "/v2/inference/deployments/" + ac.deploymentId() + "/chat/completions";
    }

    @Override
    protected Map<String, String> authHeaders() {
        return Map.of(
                "Authorization", "Bearer " + tokenProvider.getToken(),
                "AI-Resource-Group", props.aicore().resourceGroup());
    }
}
