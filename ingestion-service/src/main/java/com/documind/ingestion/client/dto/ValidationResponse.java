package com.documind.ingestion.client.dto;

public record ValidationResponse(String documentId, String outcome, String errors) {

    public boolean passed() {
        return "PASS".equalsIgnoreCase(outcome);
    }
}
