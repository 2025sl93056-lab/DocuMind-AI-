package com.documind.ingestion.client.dto;

import java.util.Map;

public record ValidationRequest(String documentId, Map<String, Object> fields) {}
