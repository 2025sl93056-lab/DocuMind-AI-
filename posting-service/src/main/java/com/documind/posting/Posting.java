package com.documind.posting;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

/** Final posted record — persisted to posting_db. documentId is the natural PK (idempotent upsert). */
@Entity
@Table(name = "posting")
public class Posting {

    @Id
    private String documentId;

    @Column(length = 4000)
    private String payload;

    @Column(nullable = false)
    private Instant postedAt;

    protected Posting() {
    }

    public Posting(String documentId, String payload) {
        this.documentId = documentId;
        this.payload = payload;
        this.postedAt = Instant.now();
    }

    public String getDocumentId() {
        return documentId;
    }

    public String getPayload() {
        return payload;
    }

    public Instant getPostedAt() {
        return postedAt;
    }
}
