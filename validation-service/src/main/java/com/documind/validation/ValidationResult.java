package com.documind.validation;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** Outcome of validating one document — persisted to validation_db. */
@Entity
@Table(name = "validation_result")
public class ValidationResult {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false)
    private String documentId;

    @Column(nullable = false)
    private String outcome; // PASS | FAIL

    @Column(length = 1000)
    private String errors;

    @Column(nullable = false)
    private Instant createdAt;

    protected ValidationResult() {
    }

    public ValidationResult(String documentId, String outcome, String errors) {
        this.documentId = documentId;
        this.outcome = outcome;
        this.errors = errors;
        this.createdAt = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public String getDocumentId() {
        return documentId;
    }

    public String getOutcome() {
        return outcome;
    }

    public String getErrors() {
        return errors;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }
}
