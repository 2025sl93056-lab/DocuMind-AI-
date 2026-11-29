package com.documind.ingestion.client;

import com.documind.ingestion.client.dto.ValidationRequest;
import com.documind.ingestion.client.dto.ValidationResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestTemplate;

@Component
public class ValidationServiceClient {

    private static final Logger log = LoggerFactory.getLogger(ValidationServiceClient.class);

    private final RestTemplate restTemplate;
    private final String baseUrl;

    public ValidationServiceClient(
            RestTemplate restTemplate,
            @Value("${validation.service.url:http://validation-service:8082}") String baseUrl) {
        this.restTemplate = restTemplate;
        this.baseUrl = baseUrl;
    }

    public ValidationResponse validate(ValidationRequest request) {
        log.debug("Calling validation-service for document {}", request.documentId());
        return restTemplate.postForObject(baseUrl + "/validate", request, ValidationResponse.class);
    }
}
