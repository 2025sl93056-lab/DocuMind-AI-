# DocuMind AI — Application Deep Dive

> A complete reference to what the system is, why it exists, and how every service works under the hood.
> Companion to `DESIGN.md`, `TEAM-CONTRIBUTIONS.md`, and `report/FULL-REPORT.md`.

---

## 1. What we built (in one paragraph)

**DocuMind AI** is an **Intelligent Document Processing (IDP)** pipeline built as **four independent microservices**. You submit a business document (e.g. an invoice); the system **extracts** its key fields with an AI model, **validates** them against business rules, and **posts** the clean record to a system of record. It demonstrates a production-shaped microservices architecture: four single-responsibility services, each with its **own database**, communicating over **three different styles** (REST, gRPC, and an async message queue), wrapped in the four classic resilience/scaling components (**API Gateway, Service Registry, Message Queue, Circuit Breaker**), containerised with Docker and orchestrated on Kubernetes.

---

## 2. Domain, problem, and use cases

### The problem
Organisations receive huge volumes of semi-structured documents — invoices, purchase orders, receipts, KYC forms. Processing them by hand is slow, error-prone, and doesn't scale. Automating it naively (one big program) creates a brittle monolith: if the AI model is slow or down, the whole thing stalls; you can't scale the busy part independently; one bug can take everything down.

### Who it helps
- **Finance / Accounts-Payable teams** — auto-capture invoice fields instead of keying them in.
- **Operations / shared-services** — triage and route documents at volume.
- **Any team integrating an LLM into a backend** — it's a clean template for calling an AI provider safely (timeouts, retries, circuit breaker, graceful degradation).

### Representative use cases
1. **Invoice automation** (the built-in example): extract vendor, invoice number, amount, currency, date → validate → post to an ERP/ledger.
2. **Receipt / expense processing** — same pipeline, different rules.
3. **KYC / onboarding document capture** — extract identity fields, validate completeness.
4. **Mailroom triage** — classify + extract, drop invalid docs into a review queue (the dead-letter topic).

### Core principle demonstrated
**Resilience through fault isolation.** The AI-backed extraction step is the least reliable link (external model, variable latency). The architecture ensures a slow or failed extraction **never cascades**: it's isolated behind a **gRPC deadline + circuit breaker** with a **fallback**, and the downstream hand-off (validation → posting) is **asynchronous** so a slow consumer can't block the producer. Each service also has its **own data store**, so no shared database couples their failures.

---

## 3. High-level architecture

```
                        ┌─────────────────────────────────────────────┐
             HTTP        │                 Kubernetes                   │
  client ──▶ Ingress ───▶  ingestion-service  (REST API + orchestrator) │
          (API Gateway)  │        │  ▲                                  │
                         │  gRPC  │  │ REST                             │
                         │        ▼  │                                  │
                         │  extraction-service     validation-service   │
                         │   (AI extract)            (business rules)    │
                         │        │                      │ publish       │
                         │        ▼                      ▼               │
                         │  extraction_db        Kafka topic             │
                         │                       "doc.validated"         │
                         │                             │ consume          │
                         │                             ▼                 │
                         │                      posting-service          │
                         │                       (final record)          │
                         └─────────────────────────────────────────────┘
   Each service has its OWN PostgreSQL database (database-per-service).
   Failed messages land on the dead-letter topic "doc.validated-dlt".
```

### Service summary

| # | Service | Responsibility | Tech | Own DB | Key endpoints / interface |
|---|---------|----------------|------|--------|---------------------------|
| 1 | **ingestion-service** | Accept uploads, orchestrate the pipeline, track status | Spring Boot 3, Java 21 | `ingestion_db` | `POST /documents`, `GET /documents/{id}`, `/actuator/health` |
| 2 | **extraction-service** | Extract fields from a document using AI | Spring Boot 3, gRPC server | `extraction_db` | gRPC `Extract(DocumentRequest)`, `/actuator/health` |
| 3 | **validation-service** | Apply business rules, publish valid docs | Spring Boot 3, Kafka producer | `validation_db` | `POST /validate`, `/actuator/health` |
| 4 | **posting-service** | Consume validated docs, write final record | Spring Boot 3, Kafka consumer | `posting_db` | `GET /postings/{id}`, `/actuator/health` |

### Ports
| Service | In-container | On this machine (host) |
|---------|--------------|------------------------|
| ingestion | 8080 (HTTP) | **18080** (8080 was taken by an unrelated app) |
| extraction | 8081 (HTTP), 9090 (gRPC) | 8081, 19090 |
| validation | 8082 | 8082 |
| posting | 8083 | 8083 |
| Kafka | 9092 (broker), 9093 (controller) | internal only |
| each PostgreSQL | 5432 | internal only |

---

## 4. Tech stack

- **Language / runtime:** Java 21 (Eclipse Temurin), Spring Boot 3.
- **Sync RPC:** gRPC via `grpc-spring-boot-starter` (net.devh) + Protocol Buffers (`document.proto`).
- **Async messaging:** Apache Kafka 3.8 in **KRaft mode** (no ZooKeeper), Spring Kafka.
- **Persistence:** PostgreSQL 16 (one instance per service), Spring Data JPA / Hibernate.
- **Resilience:** resilience4j circuit breaker + gRPC deadlines + bounded retry.
- **AI:** provider-agnostic HTTP client (mock / SAP AI Core / any OpenAI-compatible endpoint, e.g. Groq).
- **Containers:** Docker multi-stage builds, Docker Compose for local, Kubernetes (+ kustomize, NGINX Ingress) for the cluster.

---

## 5. The four services — deep dive

### 5.1 ingestion-service (the front door + orchestrator)

**Responsibility:** the only externally-exposed service. Accepts the upload, drives the pipeline, and is the single source of truth for a document's processing status.

**Key classes**
- `DocumentController` — REST API.
  - `POST /documents` (multipart `file`): persists the document as `RECEIVED`, kicks off the async pipeline, returns **202 Accepted** immediately with `{documentId, status, message}`.
  - `GET /documents/{id}`: returns current status.
- `IngestionService` — the orchestrator. `runPipeline()` is `@Async` (so the HTTP response returns instantly while processing continues on a background thread):
  1. Build a gRPC `DocumentRequest` and call extraction (`ExtractionGrpcClient.extract`).
  2. If extraction didn't return `EXTRACTED` → set status `EXTRACTION_PENDING` (the fallback) and stop.
  3. Otherwise set `EXTRACTED`, then flatten the fields into a map and call validation over REST.
  4. On validation pass → `VALIDATED`; on fail → `VALIDATION_FAILED`.
- `ExtractionGrpcClient` — the gRPC client, **wrapped by the circuit breaker** (`@CircuitBreaker(name="extractionService", fallbackMethod=...)`) and a **per-call deadline** (`stub.withDeadlineAfter(deadlineSeconds, …)`, configurable, default 2s). The fallback returns a `PENDING` result.
- `ValidationServiceClient` — simple REST client (RestTemplate) to validation.
- `UiController` + `static/index.html` — the browser test console (see §9).

**Data store — `ingestion_db`, table `documents`:** `id` (UUID, PK), `filename`, `contentType`, `content` (BYTEA — the raw bytes), `status` (enum string), `receivedAt`, `updatedAt`, `errorMessage`.

**Status lifecycle (the state machine):**
```
RECEIVED ─▶ EXTRACTED ─▶ VALIDATED         (happy path)
   │             │
   │             └─▶ VALIDATION_FAILED      (rules rejected the doc)
   └─▶ EXTRACTION_PENDING                   (extraction failed / circuit open — the fallback)
```
> Note: ingestion's own status tops out at `VALIDATED`. `POSTED` is owned by posting-service (a separate DB) because the hand-off is asynchronous — ingestion doesn't wait for it. The test console shows "POSTED" by **querying posting-service** for the final record.

---

### 5.2 extraction-service (AI field extraction)

**Responsibility:** given a document, return structured fields. It is a **gRPC server** (not REST) because it's on the synchronous hot path where a tight binary contract and low latency matter.

**Key classes**
- `ExtractionGrpcService` — implements the generated `ExtractionServiceImplBase.extract(...)`; delegates to `ExtractionProcessor`.
- `ExtractionProcessor` — orchestrates one extraction: calls the configured AI client, **persists** an `ExtractionRecord`, and maps the result into the gRPC `ExtractionResult` (status `EXTRACTED` + repeated `Field`). On any exception it persists a `FAILED` record and returns status `FAILED`.
- **AI client layer** (`ai/` package) — see §7 for the full breakdown.

**The gRPC contract (`document.proto`)** — frozen on day 1 as the M1↔M2 integration gate:
```proto
service ExtractionService { rpc Extract(DocumentRequest) returns (ExtractionResult); }
message DocumentRequest { string document_id; string filename; string content_type; bytes content; }
message ExtractionResult { string document_id; ExtractionStatus status; repeated Field fields;
                           double confidence; string model_version; string message; }
message Field { string name; string value; double confidence; }
enum ExtractionStatus { UNSPECIFIED; EXTRACTED; FAILED; PENDING; }
```

**Data store — `extraction_db`, table `extraction_record`:** `id`, `documentId`, `filename`, `status`, `confidence`, `modelVersion`, `fieldsJson` (the extracted fields as JSON text), `createdAt`.

---

### 5.3 validation-service (business rules + queue producer)

**Responsibility:** decide whether an extracted document is good enough to post, and — if so — publish it to Kafka. This is where the pipeline switches from synchronous to **asynchronous**.

**Key classes**
- `ValidationController` — `POST /validate` takes `{documentId, fields}`, runs the rules, always returns 200 with the outcome (`PASS`/`FAIL` + errors). Validation *ran successfully* either way; PASS/FAIL is data, not an HTTP error.
- `ValidationService` — the rules engine:
  - `vendor` required, `invoiceNumber` required, `amount` must parse to a positive number.
  - On **PASS**: save a `ValidationResult(PASS)` and **publish a `DocValidated` event to the `doc.validated` topic** (keyed by documentId).
  - On **FAIL**: save `ValidationResult(FAIL, errors)` and publish nothing.
- `KafkaConfig` — declares the `doc.validated` topic; `KafkaTemplate<String, DocValidated>` is the producer.

**Data store — `validation_db`, table `validation_result`:** `id`, `documentId`, `outcome` (PASS/FAIL), `errors`, `createdAt`.

---

### 5.4 posting-service (queue consumer + system of record)

**Responsibility:** consume validated documents and write the final posted record. It's the end of the pipeline.

**Key classes**
- `PostingListener` — `@KafkaListener(topics="doc.validated", groupId="posting-service")`. On each event it does an **idempotent upsert** (documentId is the primary key, so a redelivery overwrites rather than duplicates), then **manually acknowledges** the offset (`ack.acknowledge()`) — so the offset only advances after a successful write (**at-least-once** delivery).
- `KafkaConsumerConfig` — declares the dead-letter topic `doc.validated-dlt` and a `DefaultErrorHandler` with `FixedBackOff(1000ms, 2)` → **3 attempts total**, then the `DeadLetterPublishingRecoverer` routes the poisoned message to `doc.validated-dlt`. Type-header mapping lets posting deserialize validation's event into its own `DocValidated` record (services stay decoupled — no shared jar).
- `PostingController` — `GET /postings/{id}` returns the final record.

**Data store — `posting_db`, table `posting`:** `documentId` (PK), `payload` (the fields), `postedAt`.

---

## 6. Communication — what talks to what, and why

| From → To | Style | Sync/async | Why this choice | Behaviour on failure |
|-----------|-------|-----------|-----------------|----------------------|
| client → ingestion | **REST** (via Ingress) | sync | Universal, simple upload API; browser/curl friendly | Standard HTTP status codes |
| ingestion → extraction | **gRPC** | sync | Hot path; strict typed contract (`document.proto`), compact binary, low latency, streaming-ready | **Circuit breaker + 2s deadline**; on failure → fallback `EXTRACTION_PENDING` |
| ingestion → validation | **REST** | sync | Caller needs the pass/fail answer immediately; simple request/response | Caught; document left at `EXTRACTED` if unreachable |
| validation → posting | **Kafka** (`doc.validated`) | **async** | Decouples the two; posting can be slow/down without blocking validation; durable; replayable | Message persists in Kafka; retried 3×, then → `doc.validated-dlt` |

This satisfies the assignment's requirement to use **all three** communication styles, each justified.

---

## 7. The AI integration, under the hood

The whole point of extraction is calling a model — safely and portably. The design is **provider-agnostic**: switching providers is a **config change, no code change**.

### Provider selection (`AiConfig`)
At startup a single `AiExtractionClient` bean is chosen:
- `ai.mock=true` **(master override)** or `ai.provider=mock` → `MockAiExtractionClient` (canned result; zero credentials; deterministic — the demo safety net).
- `ai.provider=aicore` → `SapAiCoreExtractionClient` (OAuth2).
- `ai.provider=openai-compatible` → `OpenAiCompatibleExtractionClient` (Bearer key; Groq / OpenRouter / Together / Ollama / …).

> ⚠️ To use a real provider you must set **both** `AI_MOCK=false` **and** `AI_PROVIDER=…`.

### Shared chat logic (`AbstractChatExtractionClient`)
Both real providers extend this. Flow of one call:
1. **Build the request** — a chat-completion body with a hardened **system prompt** that demands raw JSON with the exact field names the validator needs (`vendor, invoiceNumber, amount, currency, invoiceDate`), `temperature=0`, document text truncated to 6000 chars.
2. **Call with retry** — `Retrier.withRetry(maxAttempts, backoffMs, …)` — bounded retry with fixed backoff around the HTTP call.
3. **Parse the response** — read `choices[0].message.content`, then:
   - `stripCodeFences()` — remove ```` ```json ... ``` ```` wrappers some models add.
   - parse JSON → list of fields.
   - `canonicalFieldName()` — **normalize** each field name (case-insensitive + synonyms) onto the canonical key. This is the anti-corruption layer: real LLMs vary run-to-run (e.g. `Vendor`, `TotalDue`, `invoice_no`), so `TotalDue`→`amount`, `Vendor`→`vendor`, etc. Unknown fields pass through untouched.

### SAP AI Core auth (`SapAiCoreTokenProvider`)
OAuth2 **client-credentials**: Base64 `clientId:clientSecret` → `POST authUrl` with `grant_type=client_credentials` → caches the `access_token` until ~30s before `expires_in`. Inference call adds `Authorization: Bearer <token>` + `AI-Resource-Group` header and hits `/v2/inference/deployments/{id}/chat/completions`.

### Why mock + real both exist
Vendor independence and **demo resilience** — if AI Core access or network is unavailable, the pipeline still runs end-to-end on the mock. The assignment's Secret (AI provider credentials) can hold either the AI Core service key or an OpenAI-compatible API key.

---

## 8. Resilience & scaling mechanisms (how each works)

| Mechanism | Where | How it works |
|-----------|-------|--------------|
| **Circuit Breaker** (resilience4j) | ingestion → extraction | Count-based window of 10 calls; opens at ≥50% failures; stays **OPEN 10s** (calls short-circuit to the fallback); then **HALF-OPEN** allows 3 trial calls; 3 successes → **CLOSED**. Fallback marks the doc `EXTRACTION_PENDING`. |
| **gRPC deadline** | ingestion → extraction | Per-call timeout (`extraction.grpc.deadline-seconds`, default **2s**). Configurable so a slow real AI provider gets headroom (`EXTRACTION_GRPC_DEADLINE_SECONDS=15`) without re-counting latency as failures. |
| **Retry + timeout** | extraction → AI | Connect/read timeouts on the HTTP client + bounded `Retrier` so the AI call fails fast and cleanly into the breaker. |
| **At-least-once + DLT** | validation → posting | Manual offset commit after a successful idempotent write; 3 attempts then dead-letter to `doc.validated-dlt`. No message silently lost. |
| **Persistent storage (PVC)** | all DBs + Kafka | Kubernetes PersistentVolumeClaims and Compose named volumes — data/messages survive pod/container restarts. |
| **Liveness & readiness probes** | all services | `/actuator/health/liveness` and `/readiness`; readiness includes DB. Traffic only routed to Ready pods. |
| **Self-healing (ReplicaSet)** | ingestion (2 replicas) | If a pod dies, the Deployment's ReplicaSet recreates it to restore desired count; the surviving replica keeps serving. |

---

## 9. The browser test console (what we added)

A single self-contained page (`ingestion-service/src/main/resources/static/index.html`) served at the ingestion **root** (`http://localhost:18080/`). Paste or upload a document, click **Upload & process**, and watch the badges advance `RECEIVED → EXTRACTED → VALIDATED → POSTED` with the AI-extracted fields rendered in a table.

To avoid any browser CORS (the page is one origin, posting-service is another port), ingestion exposes a tiny **read-only passthrough** `GET /ui/posting/{id}` (`UiController`) that fetches the posting record server-side over the internal network. Pasted text takes priority over a selected file (so a stray file selection can't hijack the upload).

---

## 10. Containerisation & orchestration

### Dockerfiles (per service)
Multi-stage: **build** on `maven:3.9-eclipse-temurin-21` (full JDK for `protoc`/Maven), **runtime** on `eclipse-temurin:21-jre-alpine` (JRE-only, Alpine, non-root user). Result ≈ 180 MB vs ≈ 600 MB, no build tools or source shipped.

### Docker Compose (local, one command)
`docker compose up --build` brings up 4 services + 4 PostgreSQL + Kafka (KRaft) + a `kafka-init` job that creates the topics. **Health-based `depends_on`** gates start order (DB healthy → Kafka healthy → services), a shared bridge network provides DNS by service name, **named volumes** persist data, and a committed `.env.example` documents all config.

### Kubernetes (the cluster)
- **Deployment + Service** per service; ingestion runs **2 replicas** (self-healing target).
- **ConfigMaps** for settings, **Secrets** for DB credentials (`db-secret`) and AI provider creds (`extraction-secret`).
- **PVCs** for every PostgreSQL + Kafka.
- **Ingress (NGINX)** = the **API Gateway**: external `/api/...` routes to ingestion only (path rewrite strips `/api`).
- **Kubernetes DNS** = the **Service Registry**: services reach each other by name (`extraction-service:9090`, `kafka:9092`), never by IP.
- `kustomize` (`kubectl apply -k k8s/`) and `deploy.sh` apply everything in dependency order; images are referenced by **explicit version tags** (`:1.0.0`, never `latest`).

### The four architectural components (assignment asked for ≥2; we have all four)
1. **API Gateway** → NGINX Ingress.
2. **Service Registry** → Kubernetes DNS.
3. **Message Queue** → Kafka (`doc.validated` + DLT).
4. **Circuit Breaker** → resilience4j (ingestion → extraction).

---

## 11. End-to-end traces

### Happy path
1. `POST /documents` (file) → ingestion saves `RECEIVED`, returns 202, starts async pipeline.
2. ingestion → **gRPC** `Extract` → extraction calls the AI provider → returns fields → ingestion saves `EXTRACTED`.
3. ingestion → **REST** `POST /validate` → validation rules pass → saves `PASS`, **publishes** `doc.validated` → ingestion saves `VALIDATED`.
4. posting **consumes** `doc.validated` → writes the `posting` record → acks the offset.
5. `GET /postings/{id}` (or the console) shows the final record → **POSTED**.

### Failure path A — extraction down (circuit breaker)
Extraction unreachable/slow → gRPC fails (connection refused, or deadline) → breaker counts failures → after the threshold it **opens** → subsequent calls short-circuit to the **fallback** → document saved `EXTRACTION_PENDING`. After 10s the breaker probes (half-open) and **recovers** once extraction is healthy.

### Failure path B — invalid document (validation)
Extraction succeeds but the doc lacks `vendor`/`invoiceNumber`/`amount` → validation returns FAIL → ingestion saves `VALIDATION_FAILED` → **nothing is published** to Kafka → posting never sees it.

### Failure path C — posting consumer error (DLT)
If posting throws while handling a message, the error handler retries 3× then publishes the message to `doc.validated-dlt` for later inspection — the main flow and other messages are unaffected.

---

## 12. Key design decisions (and the trade-offs)

1. **Database-per-service** — no shared schema; each service owns its data and can evolve/scale independently. Trade-off: no cross-service joins (by design).
2. **gRPC on the internal hot path, REST at the edge** — typed, compact, fast internally; universal and simple externally.
3. **Async queue for validation → posting** — decoupling + durability + replay; posting can be down without data loss.
4. **Circuit breaker + fallback on the AI-backed path** — the flaky dependency can't cascade; the system degrades gracefully to `EXTRACTION_PENDING`.
5. **Provider-agnostic AI with a mock default** — vendor independence and a deterministic demo that needs no credentials.
6. **Configurable gRPC deadline + field-name normalization** — real LLMs are slow and inconsistent; the system tolerates both without code changes.
7. **Versioned images, never `latest`** — reproducible deploys; the same tag in Compose and Kubernetes.

---

## 13. Repository map

```
DocuMind-AI-/
├── ingestion-service/      # M1: REST API, orchestrator, gRPC client, circuit breaker, test console
├── extraction-service/     # M2: gRPC server, AI provider clients (mock/aicore/openai-compatible)
├── validation-service/     # M3: business rules, Kafka producer
├── posting-service/        # M3: Kafka consumer, DLT, final record
├── proto/document.proto    # shared gRPC contract
├── k8s/                    # Deployments, Services, ConfigMaps, Secrets, PVCs, Ingress, kustomize
├── docker-compose.yml      # full local stack (one command)
├── Dockerfile.template     # canonical multi-stage build
├── deploy.sh / push-images.sh
├── demo/                   # sample documents + demo scripts + screenshot
└── report/                 # the written report
```

---

## 14. Current runtime state (this machine)
- Running on **Docker Compose**, live **Groq** AI (`openai/gpt-oss-120b`), all 9 containers healthy.
- Test console: **http://localhost:18080/** (host port 18080; 8080 on a clean machine).
- Kubernetes self-healing demo requires a cluster (`minikube`) not present here; manifests validate via `kubectl kustomize k8s/`.
