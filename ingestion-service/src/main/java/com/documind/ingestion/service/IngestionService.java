package com.documind.ingestion.service;

import com.documind.grpc.DocumentRequest;
import com.documind.grpc.ExtractionResult;
import com.documind.grpc.ExtractionStatus;
import com.documind.ingestion.client.ValidationServiceClient;
import com.documind.ingestion.client.dto.ValidationRequest;
import com.documind.ingestion.client.dto.ValidationResponse;
import com.documind.ingestion.domain.Document;
import com.documind.ingestion.domain.DocumentRepository;
import com.documind.ingestion.domain.DocumentStatus;
import com.documind.ingestion.grpc.ExtractionGrpcClient;
import com.google.protobuf.ByteString;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class IngestionService {

    private static final Logger log = LoggerFactory.getLogger(IngestionService.class);

    private final DocumentRepository repository;
    private final ExtractionGrpcClient extractionClient;
    private final ValidationServiceClient validationClient;

    public IngestionService(DocumentRepository repository,
                            ExtractionGrpcClient extractionClient,
                            ValidationServiceClient validationClient) {
        this.repository = repository;
        this.extractionClient = extractionClient;
        this.validationClient = validationClient;
    }

    @Transactional
    public Document createDocument(MultipartFile file) throws IOException {
        Document doc = new Document();
        doc.setId(UUID.randomUUID());
        doc.setFilename(file.getOriginalFilename() != null ? file.getOriginalFilename() : "unknown");
        doc.setContentType(file.getContentType());
        doc.setContent(file.getBytes());
        doc.setStatus(DocumentStatus.RECEIVED);
        doc.setReceivedAt(LocalDateTime.now());
        doc.setUpdatedAt(LocalDateTime.now());
        return repository.save(doc);
    }

    // Runs async so POST /documents returns 202 immediately while pipeline continues
    @Async
    @Transactional
    public void runPipeline(UUID documentId) {
        Document doc = repository.findById(documentId)
                .orElseThrow(() -> new IllegalArgumentException("Document not found: " + documentId));

        log.info("Pipeline starting for document {}", documentId);

        // --- Step 1: gRPC extraction (circuit breaker applied inside ExtractionGrpcClient) ---
        DocumentRequest grpcRequest = DocumentRequest.newBuilder()
                .setDocumentId(doc.getId().toString())
                .setFilename(doc.getFilename())
                .setContentType(doc.getContentType() != null ? doc.getContentType() : "application/octet-stream")
                .setContent(ByteString.copyFrom(doc.getContent()))
                .build();

        ExtractionResult result = extractionClient.extract(grpcRequest);

        if (result.getStatus() != ExtractionStatus.EXTRACTED) {
            // Circuit breaker opened or extraction genuinely failed — fallback per spec
            updateStatus(doc, DocumentStatus.EXTRACTION_PENDING,
                    "Extraction unavailable: " + result.getMessage());
            log.warn("Document {} → EXTRACTION_PENDING: {}", documentId, result.getMessage());
            return;
        }

        updateStatus(doc, DocumentStatus.EXTRACTED, null);
        log.info("Document {} → EXTRACTED", documentId);

        // --- Step 2: REST validation ---
        List<Map<String, Object>> fields = result.getFieldsList().stream()
                .map(f -> Map.<String, Object>of(
                        "name", f.getName(),
                        "value", f.getValue(),
                        "confidence", f.getConfidence()))
                .toList();

        try {
            ValidationResponse validation = validationClient.validate(
                    new ValidationRequest(doc.getId().toString(), fields));

            if (validation.valid()) {
                updateStatus(doc, DocumentStatus.VALIDATED, null);
                log.info("Document {} → VALIDATED", documentId);
            } else {
                updateStatus(doc, DocumentStatus.VALIDATION_FAILED,
                        String.join("; ", validation.errors()));
                log.warn("Document {} → VALIDATION_FAILED", documentId);
            }
        } catch (Exception e) {
            // validation-service not yet deployed — stay at EXTRACTED, do not fail hard
            log.warn("Validation service unreachable for {} (not yet deployed?): {}",
                    documentId, e.getMessage());
            updateStatus(doc, DocumentStatus.EXTRACTED,
                    "Validation service unavailable: " + e.getMessage());
        }
    }

    private void updateStatus(Document doc, DocumentStatus status, String errorMessage) {
        doc.setStatus(status);
        doc.setUpdatedAt(LocalDateTime.now());
        doc.setErrorMessage(errorMessage);
        repository.save(doc);
    }
}
