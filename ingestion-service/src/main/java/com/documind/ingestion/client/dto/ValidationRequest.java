package com.documind.ingestion.client.dto;

import java.util.List;
import java.util.Map;

public record ValidationRequest(String documentId, List<Map<String, Object>> fields) {}
