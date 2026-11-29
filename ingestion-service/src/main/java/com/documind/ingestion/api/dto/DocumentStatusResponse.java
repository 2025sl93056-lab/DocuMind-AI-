package com.documind.ingestion.api.dto;

import java.time.LocalDateTime;
import java.util.UUID;

public record DocumentStatusResponse(
        UUID documentId,
        String filename,
        String status,
        LocalDateTime receivedAt,
        LocalDateTime updatedAt,
        String errorMessage
) {}
