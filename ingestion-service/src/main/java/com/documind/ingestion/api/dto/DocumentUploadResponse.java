package com.documind.ingestion.api.dto;

import java.util.UUID;

public record DocumentUploadResponse(UUID documentId, String status, String message) {}
