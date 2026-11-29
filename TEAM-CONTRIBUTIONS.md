# DocuMind AI — Team Contribution Plan (4 Members)
### Scalable Services Assignment 2 · Deadline 2026-12-05 (strict)

Companion to [DESIGN.md](DESIGN.md). Ownership model: **each member owns one vertical slice end-to-end** (service code + its Dockerfile + its Kubernetes manifests + its DB) **plus assigned cross-cutting + report + demo duties**. Member 4 owns no service code but owns all platform/DevOps + report compilation to keep the load balanced.

---

## 0. At-a-glance

| Member | Role | Owns (service) | Headline cross-cutting | Demo duty |
|--------|------|----------------|------------------------|-----------|
| **M1** | Ingestion & Resilience Lead | ingestion-service | **Circuit Breaker** (resilience4j) + **API Gateway** (Ingress) | Circuit-breaker demo (a) |
| **M2** | Extraction & SAP AI Core Lead | extraction-service | **SAP AI Core** integration + **gRPC** contract | Happy-path end-to-end |
| **M3** | Validation, Posting & Messaging Lead | validation-service + posting-service | **Message Queue** (Kafka producer+consumer) | Queue producer/consumer |
| **M4** | Platform, DevOps & Report Lead | — (platform) | **Docker Compose**, **Registry**, **Service Registry/DNS**, **persistent storage**, **README**, report compile | Self-healing demo (b) |

---

## 1. Member 1 — Ingestion & Resilience Lead

**Service code (ingestion-service, Spring Boot 3 / Java 21, PostgreSQL)**
- [ ] `POST /documents` (accept upload), `GET /documents/{id}` (status), `GET /actuator/health` (+ liveness/readiness groups).
- [ ] Orchestrate pipeline: call extraction (gRPC) → validation (REST) → track status (`RECEIVED → EXTRACTED → VALIDATED → POSTED / EXTRACTION_PENDING`).
- [ ] Own `ingestion_db` schema (documents, status, timestamps).
- [ ] gRPC **client** to extraction-service; REST **client** to validation-service.

**Cross-cutting**
- [ ] **Circuit Breaker (resilience4j)** on `ingestion → extraction`: window 10, failure-rate 50%, call timeout 2s, open-state wait 10s, half-open 3 trial calls. Fallback → mark `EXTRACTION_PENDING`.
- [ ] **API Gateway**: Kubernetes **Ingress** (NGINX) routing external traffic to ingestion only.

**Docker / K8s (own slice)**
- [ ] `ingestion-service` multi-stage Dockerfile (+ base-image justification, 2–3 lines).
- [ ] Deployment (**2 replicas** — self-healing target) + Service + ConfigMap (breaker/timeout config) + probes + resource requests/limits.
- [ ] Ingress manifest.

**Report / Demo**
- [ ] Report §2 (Core principle: resilience/fault isolation) + §4 decision "circuit breaker on AI-backed path".
- [ ] **Failure demo (a)**: healthy → kill extraction → breaker opens → fallback → restart → recovery; capture screenshots with commands visible; state threshold/timeout/reset.

---

## 2. Member 2 — Extraction & SAP AI Core Lead

**Service code (extraction-service, Spring Boot 3, PostgreSQL)**
- [ ] gRPC **server** implementing `Extract(DocumentRequest) → ExtractionResult`.
- [ ] Own and publish the shared **`document.proto`** contract (coordinate versions with M1).
- [ ] `GET /actuator/health` (+ liveness/readiness).
- [ ] Own `extraction_db` schema (raw doc ref, extracted fields, confidence, model version).

**AI extraction (SAP AI Core + open-source fallback)**
- [ ] **Provider-agnostic, env-driven client** — one HTTP client, provider selected by config: `AI_PROVIDER` (`aicore` | `openai-compatible`), `AI_BASE_URL`, `AI_API_KEY`, `AI_MODEL`. Switching providers is a config change, **no code change**.
- [ ] **SAP AI Core path** (`AI_PROVIDER=aicore`, default): OAuth2 client-credentials flow (clientid/secret/token-url from Secret) → call the deployed model inference endpoint.
- [ ] **Open-source fallback path** (`AI_PROVIDER=openai-compatible`): any OpenAI-compatible endpoint — OpenRouter / Together / Groq free tier, or a local Hyperspace / Ollama endpoint — same request/response shape, chosen when SAP AI Core access is unavailable.
- [ ] **Timeout + retry** around the AI call regardless of provider (so extraction fails fast and cleanly into M1's breaker).
- [ ] **`aicore.mock=true/false` Spring profile** — real provider by default, canned result as live-demo safety net (see DESIGN.md §10).

**Docker / K8s (own slice)**
- [ ] `extraction-service` multi-stage Dockerfile + base-image justification.
- [ ] Deployment + Service + probes + resource requests/limits + ConfigMap (`AI_PROVIDER` / `AI_BASE_URL` / `AI_MODEL`, timeouts).
- [ ] **Secret** for the AI provider credentials — **either** SAP AI Core OAuth2 service key **or** the open-source fallback `AI_API_KEY`.

**Report / Demo**
- [ ] Report §1 (Domain & objectives — IDP + SAP AI Core context) + §4 decision "gRPC for internal hot path" + the AI integration write-up (AI Core **and** the open-source fallback rationale: vendor-independence / demo resilience if AI Core access is unavailable).
- [ ] Drive the **happy-path live demo** (verified sample document end-to-end).

---

## 3. Member 3 — Validation, Posting & Messaging Lead

**Service code (two simple, tightly-coupled services, Spring Boot 3, PostgreSQL each)**
- [ ] **validation-service**: `POST /validate` applies business rules; on pass, **publishes to the `doc.validated` Kafka topic**; `GET /actuator/health`. Own `validation_db` (rules outcome, errors).
- [ ] **posting-service**: **consumes the `doc.validated` topic**, writes final record; `GET /postings/{id}`, `GET /actuator/health`. Own `posting_db` (final posted records).

**Cross-cutting**
- [ ] **Message Queue (Apache Kafka, KRaft mode — no ZooKeeper)**: create the `doc.validated` topic (partitions + a posting-service consumer group), **at-least-once delivery with manual offset commit (ack)**, **dead-letter topic `doc.validated-dlt` via `DeadLetterPublishingRecoverer` + `DefaultErrorHandler`/`FixedBackOff`**; demonstrate a working producer + consumer.

**Docker / K8s (own slices)**
- [ ] Dockerfiles for validation-service and posting-service + base-image justification.
- [ ] Deployment + Service + probes + resource requests/limits + ConfigMap for both; Kafka (KRaft) Deployment + Service (single broker, PVC-backed so messages survive restarts — PVC template from M4).

**Report / Demo**
- [ ] Report §3 **communication table** (REST + gRPC + queue, all justified) + §4 decision "async queue for validation→posting".
- [ ] Demonstrate queue producer/consumer behaviour (message persists while posting is down → recovers).

---

## 4. Member 4 — Platform, DevOps & Report Lead

**Docker (whole-app)**
- [ ] Author the **Dockerfile template** (multi-stage `maven:3.9-eclipse-temurin-21` builder → `eclipse-temurin:21-jre-alpine` runtime) that M1–M3 reuse.
- [ ] **docker-compose.yml**: `docker compose up --build` brings up 4 services + 4 PostgreSQL + Kafka (KRaft) (+ gateway); **health-based `depends_on`**, shared network, **named volumes**, committed **`.env.example`**.
- [ ] **Registry**: build + push all images to Docker Hub with **explicit version tags** (`<user>/ingestion-service:1.0.0`, etc.); ensure **k8s manifests reference the same tags** (never `latest`).
- [ ] Measure and record **before/after Docker** steps + times.

**Kubernetes (cross-cutting)**
- [ ] **Persistent storage**: PVC template for every PostgreSQL (data survives pod restarts).
- [ ] **Secret** for all DB credentials; shared **ConfigMap** conventions.
- [ ] **Service Registry**: document/verify **Kubernetes DNS** (services reached by name, not IP).
- [ ] Enforce **resource requests/limits** consistency across all 8+ manifests.
- [ ] Namespace, apply order, and a single `kubectl apply -k` / kustomize or `deploy.sh`.

**Report / Demo / Docs**
- [ ] **README** with exact one-command run steps (Compose + k8s).
- [ ] **Compile the 10–12 page report**; author §5 (Docker), §6 (Kubernetes), §8 (Conclusion), and the architecture diagram; add §4 decision "database per service / versioned images".
- [ ] **Failure demo (b) self-healing**: `kubectl get pods -w`, delete an ingestion pod, show ReplicaSet restoring it while requests still succeed; capture screenshots; write the 3–4 line ReplicaSet explanation.
- [ ] Own the live-demo run sheet and timing (10 min).

---

## 5. Requirement coverage matrix (every assignment item → owner)

> This proves nothing in the brief is dropped. If a row has no owner, it's a gap.

| # | Assignment requirement | Owner(s) |
|---|------------------------|----------|
| P1-1 | Four services, single responsibility, **own data store** | M1 / M2 / M3 / M3 |
| P1-2 | **Core principle** stated + demonstrated | M1 |
| P1-3 | Communication — **REST** | M1 |
| P1-4 | Communication — **gRPC** | M2 (+M1 client) |
| P1-5 | Communication — **message queue (async)** | M3 |
| P1-6 | Communication **justification table + failure behaviour** | M3 |
| P1-7 | Architectural component — **API Gateway (Ingress)** | M1 |
| P1-8 | Architectural component — **Service Registry (k8s DNS)** | M4 |
| P1-9 | Architectural component — **Message Queue (Kafka)** | M3 |
| P1-10 | Architectural component — **Circuit Breaker (resilience4j)** | M1 |
| P1-11 | **Documented API + `/health`** on every service | M1 / M2 / M3 (each) |
| P1-12 | **Service table** | M3 + M4 |
| P1-13 | **≥3 architecture decisions** | all (1 each) |
| K8s-1 | **Deployment + Service** per service | each owner |
| K8s-2 | **≥2 replicas** for self-healing service | M1 (ingestion) |
| K8s-3 | **ConfigMap** for settings | each + M4 |
| K8s-4 | **Secret** — AI provider creds (AI Core OR open-source key) | M2 |
| K8s-5 | **Secret** — DB credentials | M4 |
| K8s-6 | **Liveness + readiness probes** | each owner |
| K8s-7 | **Resource requests + limits** | each owner (M4 consistency) |
| K8s-8 | **Persistent storage (PVC)** for DBs | M4 |
| K8s-9 | **Explicit version-tag image refs** (not latest) | M4 |
| P2-1 | **Dockerfile per service** + base-image justification | each owner (M4 template) |
| P2-2 | **Docker Compose** up --build, health order, network, named volumes, `.env.example` | M4 |
| P2-3 | **Registry push** w/ version tags + same tags in k8s | M4 |
| P2-4 | **Before/after Docker** comparison + measured times | M4 |
| F-a | **Circuit-breaker demo** full sequence + stated threshold/timeout/reset | M1 |
| F-b | **Self-healing demo** (`kubectl` sequence) + ReplicaSet explanation | M4 |
| F-c | **Evidence** — screenshots with command visible | M1 (a) + M4 (b) |
| D-1 | **Report 10–12 pages**, 8 sections | §1 M2 · §2 M1 · §3 M3 · §4 all · §5 M4 · §6 M4 · §7 M1+M4 · §8 M4 (M4 compiles) |
| D-2 | **Source code + artifacts + README** exact run steps | each code + M4 README |
| D-3 | **Failure demo evidence** | M1 + M4 |
| D-4 | **Live demo** (PPT not required; report + live app) | M2 happy-path · M1 CB · M4 self-healing · all present |

---

## 6. Shared timeline (Nov 28 → Dec 5)

| Day | Date | M1 | M2 | M3 | M4 |
|-----|------|----|----|----|----|
| 1 | Nov 28 Fri | ingestion skeleton + health | extraction skeleton + **`document.proto`** | validation+posting skeletons + health | repo, Dockerfile template, compose skeleton |
| 2 | Nov 29 Sat | gRPC client + REST API | **AI Core auth + first real extraction** | validation rules + Kafka publish | PostgreSQL + Kafka (KRaft) in compose, `.env.example` |
| 3 | Nov 30 Sun | orchestration + status tracking | extraction persists results | posting consumes `doc.validated` | **full happy-path green in Compose (all integrate)** |
| 4 | Dec 1 Mon | **circuit breaker + fallback** | **timeout/retry + mock profile** | durable topic, DLT, offset commits | Dockerfiles finalized per service |
| 5 | Dec 2 Tue | Ingress + probes/limits | AI Core Secret + probes/limits | Kafka + probes/limits | **push images to Docker Hub (`:1.0.0`)**, PVC + DB Secret |
| 6 | Dec 3 Wed | ingestion Deploy (2 replicas) | extraction Deploy | validation/posting Deploy | **deploy to minikube/kind, full pipeline green on cluster** |
| 7 | Dec 4 Thu | **record demo (a)** + report §2/§4/§7 | report §1/§4 + rehearse happy path | report §3/§4 | **record demo (b)** + compile report §5/§6/§8 + README |
| 8 | Dec 5 Fri | — dry-run full live demo together · finalize · **submit** — | | | |

---

## 7. Integration checkpoints (no surprises on the last day)

- **End of Day 1:** `document.proto` frozen and shared (M2 → all); every service returns `/actuator/health`.
- **End of Day 3:** happy path works in Docker Compose end-to-end (hard gate).
- **End of Day 5:** all images on Docker Hub with identical version tags used in manifests.
- **End of Day 6:** full stack green on the cluster; ingestion at 2 replicas.
- **End of Day 7:** both failure demos recorded with command-visible screenshots; report drafted.

---

## 8. Definition of done (per service, before a member marks their slice complete)
- [ ] Single responsibility + own DB · documented API · `/actuator/health`.
- [ ] Multi-stage Dockerfile builds; image pushed with a version tag.
- [ ] Deployment + Service + probes + resource requests/limits + ConfigMap/Secret as needed.
- [ ] Runs in Compose **and** on the cluster; reachable by DNS name.
- [ ] Its report paragraph + architecture decision written.
