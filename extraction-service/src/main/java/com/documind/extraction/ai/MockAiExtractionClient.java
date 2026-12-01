package com.documind.extraction.ai;

import com.documind.extraction.ai.dto.ExtractedField;
import com.documind.extraction.ai.dto.ExtractionOutcome;

import java.util.List;

/**
 * Canned extraction result. Default provider so the service runs end-to-end
 * with zero credentials, and the live-demo safety net if a real provider is
 * slow or unreachable.
 */
public class MockAiExtractionClient implements AiExtractionClient {

    private final AiProperties props;

    public MockAiExtractionClient(AiProperties props) {
        this.props = props;
    }

    @Override
    public ExtractionOutcome extract(String documentId, String filename, String contentType, byte[] content) {
        // Field names MUST match validation-service's business rules
        // (vendor, invoiceNumber, amount) so the pipeline passes validation and
        // publishes to the doc.validated topic. These are the canonical keys.
        List<ExtractedField> fields = List.of(
                new ExtractedField("invoiceNumber", "INV-2026-0001", 0.98),
                new ExtractedField("vendor", "Acme Supplies GmbH", 0.95),
                new ExtractedField("amount", "1250.00", 0.93),
                new ExtractedField("currency", "EUR", 0.99),
                new ExtractedField("invoiceDate", "2026-11-20", 0.90)
        );
        return new ExtractionOutcome(fields, 0.95, props.model() + " (mock)");
    }
}
