package com.documind.validation;

import java.time.Instant;
import java.util.Map;

/**
 * Event published to the {@code doc.validated} Kafka topic when a document passes validation.
 * This is the contract shared (by shape) with posting-service's consumer copy.
 */
public record DocValidated(
        String documentId,
        Map<String, Object> fields,
        Instant validatedAt
) {
}
