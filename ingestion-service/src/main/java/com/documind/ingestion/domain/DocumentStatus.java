package com.documind.ingestion.domain;

public enum DocumentStatus {
    RECEIVED,
    EXTRACTED,
    VALIDATED,
    POSTED,
    EXTRACTION_PENDING,
    VALIDATION_FAILED
}
