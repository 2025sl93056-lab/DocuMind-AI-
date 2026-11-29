package com.documind.posting;

import java.time.Instant;
import java.util.Map;

/**
 * Consumer-side copy of the {@code doc.validated} event shape produced by validation-service.
 * Kept as its own type so the services stay decoupled (no shared jar).
 */
public record DocValidated(
        String documentId,
        Map<String, Object> fields,
        Instant validatedAt
) {
}
