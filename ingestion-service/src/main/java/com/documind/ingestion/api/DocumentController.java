package com.documind.ingestion.api;

import com.documind.ingestion.api.dto.DocumentStatusResponse;
import com.documind.ingestion.api.dto.DocumentUploadResponse;
import com.documind.ingestion.domain.Document;
import com.documind.ingestion.domain.DocumentRepository;
import com.documind.ingestion.service.IngestionService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.util.UUID;

@RestController
@RequestMapping("/documents")
public class DocumentController {

    private final IngestionService ingestionService;
    private final DocumentRepository repository;

    public DocumentController(IngestionService ingestionService, DocumentRepository repository) {
        this.ingestionService = ingestionService;
        this.repository = repository;
    }

    /**
     * POST /documents
     * Accepts a multipart file, persists it as RECEIVED, fires the async pipeline,
     * and returns 202 Accepted immediately.
     */
    @PostMapping(consumes = "multipart/form-data")
    public ResponseEntity<DocumentUploadResponse> upload(
            @RequestParam("file") MultipartFile file) throws IOException {

        Document doc = ingestionService.createDocument(file);
        ingestionService.runPipeline(doc.getId());

        return ResponseEntity.accepted().body(
                new DocumentUploadResponse(
                        doc.getId(),
                        doc.getStatus().name(),
                        "Document received — processing started"));
    }

    /**
     * GET /documents/{id}
     * Returns the current processing status of a previously uploaded document.
     */
    @GetMapping("/{id}")
    public ResponseEntity<DocumentStatusResponse> status(@PathVariable UUID id) {
        return repository.findById(id)
                .map(doc -> ResponseEntity.ok(new DocumentStatusResponse(
                        doc.getId(),
                        doc.getFilename(),
                        doc.getStatus().name(),
                        doc.getReceivedAt(),
                        doc.getUpdatedAt(),
                        doc.getErrorMessage())))
                .orElse(ResponseEntity.notFound().build());
    }
}
