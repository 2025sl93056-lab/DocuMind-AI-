package com.documind.extraction.ai.dto;

import java.util.List;

public record ExtractionOutcome(List<ExtractedField> fields, double confidence, String modelVersion) {
}
