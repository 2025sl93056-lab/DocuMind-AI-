package com.documind.extraction.service;

import com.documind.extraction.ai.AiExtractionClient;
import com.documind.extraction.ai.dto.ExtractionOutcome;
import com.documind.extraction.persistence.ExtractionRecord;
import com.documind.extraction.persistence.ExtractionRecordRepository;
import com.documind.grpc.DocumentRequest;
import com.documind.grpc.ExtractionResult;
import com.documind.grpc.ExtractionStatus;
import com.documind.grpc.Field;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

/**
 * Orchestrates one extraction: calls the configured AI provider, persists the
 * result to extraction_db, and maps it to the gRPC response.
 */
@Service
public class ExtractionProcessor {

    private static final Logger log = LoggerFactory.getLogger(ExtractionProcessor.class);

    private final AiExtractionClient ai;
    private final ExtractionRecordRepository repo;
    private final ObjectMapper mapper;

    public ExtractionProcessor(AiExtractionClient ai, ExtractionRecordRepository repo, ObjectMapper mapper) {
        this.ai = ai;
        this.repo = repo;
        this.mapper = mapper;
    }

    public ExtractionResult extract(DocumentRequest req) {
        String docId = req.getDocumentId();
        try {
            ExtractionOutcome outcome = ai.extract(
                    docId, req.getFilename(), req.getContentType(), req.getContent().toByteArray());
            persist(docId, req.getFilename(), "EXTRACTED", outcome);

            ExtractionResult.Builder b = ExtractionResult.newBuilder()
                    .setDocumentId(docId)
                    .setStatus(ExtractionStatus.EXTRACTED)
                    .setConfidence(outcome.confidence())
                    .setModelVersion(outcome.modelVersion())
                    .setMessage("ok");
            outcome.fields().forEach(f -> b.addFields(Field.newBuilder()
                    .setName(f.name()).setValue(f.value()).setConfidence(f.confidence()).build()));
            return b.build();
        } catch (Exception e) {
            log.warn("Extraction failed for {}: {}", docId, e.getMessage());
            persistFailure(docId, req.getFilename());
            return ExtractionResult.newBuilder()
                    .setDocumentId(docId)
                    .setStatus(ExtractionStatus.FAILED)
                    .setMessage("extraction failed: " + e.getMessage())
                    .build();
        }
    }

    private void persist(String docId, String filename, String status, ExtractionOutcome o) {
        try {
            ExtractionRecord r = new ExtractionRecord();
            r.setDocumentId(docId);
            r.setFilename(filename);
            r.setStatus(status);
            r.setConfidence(o.confidence());
            r.setModelVersion(o.modelVersion());
            r.setFieldsJson(mapper.writeValueAsString(o.fields()));
            repo.save(r);
        } catch (Exception e) {
            log.error("Could not persist extraction record for {}: {}", docId, e.getMessage());
        }
    }

    private void persistFailure(String docId, String filename) {
        try {
            ExtractionRecord r = new ExtractionRecord();
            r.setDocumentId(docId);
            r.setFilename(filename);
            r.setStatus("FAILED");
            r.setModelVersion("n/a");
            r.setFieldsJson("[]");
            repo.save(r);
        } catch (Exception ignored) {
            // best-effort
        }
    }
}
