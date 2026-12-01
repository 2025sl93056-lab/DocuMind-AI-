# DocuMind AI — Workflow & Conditions

End-to-end execution of a document through the four services, including every decision/branch.
Diagrams are **Mermaid** (render automatically on GitHub and most Markdown/report tools). A rendered
PNG is at [`demo/workflow-diagram.png`](demo/workflow-diagram.png).

> Each service owns its **own** PostgreSQL database: `ingestion_db`, `extraction_db`, `validation_db`, `posting_db`.

---

## 1. Pipeline flow (with conditions)

```mermaid
flowchart TD
  A(["Client uploads a document"]) --> B["ingestion-service — POST /documents<br/>save status RECEIVED, return 202 Accepted (async pipeline starts)"]
  B --> C["ingestion → extraction<br/>gRPC Extract() — wrapped by circuit breaker + per-call deadline"]
  C --> CB{"Circuit OPEN, deadline exceeded,<br/>or call failed?"}
  CB -- "yes" --> PEND["Fallback → status = EXTRACTION_PENDING<br/>(pipeline stops; retried later)"]:::bad
  CB -- "no" --> X["extraction-service → AI provider<br/>mock / SAP AI Core / OpenAI-compatible — with timeout + retry"]
  X --> XP["parse response → strip code fences → normalize field names<br/>persist extraction_record"]
  XP --> XOK{"extraction succeeded?"}
  XOK -- "no" --> PEND
  XOK -- "yes" --> EXTR["status = EXTRACTED"]:::ok
  EXTR --> V["ingestion → validation<br/>REST POST /validate {fields}"]
  V --> VR{"rules pass?<br/>vendor + invoiceNumber + positive amount"}
  VR -- "no" --> VFAIL["validation saves FAIL → status = VALIDATION_FAILED<br/>(nothing published to Kafka)"]:::bad
  VR -- "yes" --> VPASS["validation saves PASS → publishes event → status = VALIDATED"]:::ok
  VPASS --> KQ[("Kafka topic<br/>doc.validated")]
  KQ --> P["posting-service consumes<br/>consumer group, manual ack = at-least-once"]
  P --> POK{"record written OK?"}
  POK -- "yes" --> POST["write posting record → commit offset<br/>(final state: POSTED)"]:::ok
  POK -- "no — after 3 attempts" --> DLT[("Dead-letter topic<br/>doc.validated-dlt")]:::bad
  POST --> G(["GET /postings/{id} returns the final record"])

  classDef ok fill:#dcfce7,stroke:#16a34a,color:#064e3b;
  classDef bad fill:#fee2e2,stroke:#dc2626,color:#7f1d1d;
```

---

## 2. Sequence (who calls whom, with the conditional blocks)

```mermaid
sequenceDiagram
  autonumber
  actor U as Client
  participant I as ingestion-service
  participant X as extraction-service
  participant AI as AI provider
  participant V as validation-service
  participant K as Kafka doc.validated
  participant P as posting-service

  U->>I: POST /documents (REST, multipart file)
  I-->>U: 202 Accepted, status RECEIVED
  Note over I: async pipeline begins on a background thread
  I->>X: gRPC Extract, with circuit breaker and deadline
  alt circuit OPEN, deadline exceeded, or failure
    X--xI: no usable result
    Note over I: fallback, status EXTRACTION_PENDING, stop
  else call succeeds
    X->>AI: chat completion, with timeout and retry
    AI-->>X: JSON fields
    Note over X: strip fences, normalize names, persist extraction_record
    X-->>I: ExtractionResult EXTRACTED with fields
    Note over I: status EXTRACTED
    I->>V: POST /validate with fields (REST)
    alt rules fail
      V-->>I: outcome FAIL with errors
      Note over I: status VALIDATION_FAILED, nothing published
    else rules pass
      V->>K: publish doc.validated (async)
      V-->>I: outcome PASS
      Note over I: status VALIDATED
      K->>P: deliver doc.validated
      alt processing fails 3x
        P->>K: route to doc.validated-dlt
      else success
        Note over P: write posting record, ack offset, POSTED
      end
    end
  end
  U->>P: GET /postings by id
  P-->>U: final posted record
```

---

## 3. Status / branch reference

| Stage | Trigger | Resulting status | Published to Kafka? | Posting record? |
|-------|---------|------------------|---------------------|-----------------|
| Upload accepted | `POST /documents` | `RECEIVED` | — | — |
| Extraction OK | gRPC returns `EXTRACTED` | `EXTRACTED` | — | — |
| Extraction unavailable | circuit open / deadline / failure | **`EXTRACTION_PENDING`** (fallback) | no | no |
| Validation rejects | missing `vendor`/`invoiceNumber`/`amount` | **`VALIDATION_FAILED`** | no | no |
| Validation passes | rules satisfied | `VALIDATED` | **yes** (`doc.validated`) | pending consume |
| Posting consumes OK | consumer writes + acks | `POSTED`* | — | **yes** |
| Posting fails 3× | consumer error handler | — | — | → `doc.validated-dlt` |

\* `POSTED` is owned by posting-service (its own DB). ingestion's own status tops out at `VALIDATED`; the test console shows "POSTED" by querying posting-service for the final record.

---

## 4. Resilience conditions at a glance
- **Circuit breaker** (ingestion→extraction): opens at ≥50% failures over a 10-call window, stays open 10s, then 3 half-open trial calls decide close/reopen. Open ⇒ `EXTRACTION_PENDING` fallback.
- **gRPC deadline**: per-call timeout (`extraction.grpc.deadline-seconds`, default 2s; raised for slow real AI). Exceeded ⇒ counts as a breaker failure ⇒ fallback.
- **AI call**: connect/read timeouts + bounded retry inside extraction, so it fails fast and cleanly into the breaker.
- **Kafka at-least-once + DLT**: offset committed only after a successful idempotent write; 3 attempts then dead-letter.
