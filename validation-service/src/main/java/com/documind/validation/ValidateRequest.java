package com.documind.validation;

import jakarta.validation.constraints.NotBlank;
import java.util.Map;

/** Request body for POST /validate — the extracted document handed over by the pipeline. */
public record ValidateRequest(
        @NotBlank String documentId,
        Map<String, Object> fields
) {
}
