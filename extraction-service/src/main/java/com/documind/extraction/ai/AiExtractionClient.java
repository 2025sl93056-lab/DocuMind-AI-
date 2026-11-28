package com.documind.extraction.ai;

import com.documind.extraction.ai.dto.ExtractionOutcome;

/**
 * Provider-agnostic extraction contract. Implementations: mock, SAP AI Core,
 * and any OpenAI-compatible endpoint. The active one is chosen by config
 * (ai.provider / ai.mock) with no code change.
 */
public interface AiExtractionClient {
    ExtractionOutcome extract(String documentId, String filename, String contentType, byte[] content);
}
