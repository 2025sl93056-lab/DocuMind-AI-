# DocuMind AI — Viva / Demo Study Guide

Everything to understand before the demo, built up from fundamentals and mapped to **our** app
(`DocuMind AI` — a 4-service document-processing pipeline) and to the Assignment-2 brief.
Each topic has: **Plain explanation → How it's in our app → Likely questions & answers.**

---

## PART A — The 30-second summary (say this first in the demo)
> "DocuMind AI is an Intelligent Document Processing pipeline of **four microservices**. You upload a document; **ingestion** orchestrates it; **extraction** pulls fields using an AI model (over **gRPC**); **validation** checks business rules (over **REST**) and publishes to a **Kafka** queue; **posting** consumes the queue and stores the final record. Each service has its **own PostgreSQL database**. Our **core principle is resilience / fault isolation** — the AI step is protected by a **circuit breaker**, and the last hand-off is **asynchronous** so no slow service can block the pipeline. It runs with **Docker Compose** locally and on **Kubernetes** with an **NGINX Ingress gateway** and **Kubernetes DNS** for service discovery."

### The four services
| Service | One-line job | Talks via | Own DB |
|---|---|---|---|
| ingestion | front door + orchestrator | receives REST, calls gRPC + REST | ingestion_db |
| extraction | AI field extraction | gRPC server | extraction_db |
| validation | business rules + publish | REST server, Kafka producer | validation_db |
| posting | store final record | Kafka consumer | posting_db |

---

## PART B — Fundamentals by topic

### 1. Microservices (vs. monolith)
**Plain:** A **monolith** is one big program where all features live together and deploy as one unit. **Microservices** split the system into small, independent programs, each doing one job, each deployable on its own. Benefits: scale/upgrade/restart each part independently, and a failure in one is contained. Cost: more moving parts, network calls, and operational complexity.
**Key rules in the brief:** each service has (a) a **single responsibility**, (b) its **own data store**, (c) a documented API, (d) a `/health` endpoint.
**In our app:** 4 services, each one job, each with its own PostgreSQL DB; every service exposes `/actuator/health`.
**Q&A:**
- *Why database-per-service?* So services are truly independent — no shared schema coupling them; one DB can change/scale/fail without affecting others. Trade-off: no cross-service SQL joins (you integrate via APIs/events).
- *Why not a monolith here?* The AI step is slow/unreliable; isolating it lets us scale and protect just that part, and keep the rest running when it fails.

### 2. Our core principle: Resilience & Fault Isolation
**Plain:** "Resilience" = the system keeps working (or degrades gracefully) when a part fails. "Fault isolation" = a failure in one component doesn't spread to others.
**How we demonstrate it:** the unreliable dependency (AI extraction) is isolated behind a **circuit breaker + timeout + fallback**, and validation→posting is **asynchronous** (a queue) so a slow/down posting service never blocks validation.
**Q&A:**
- *State your principle in one line.* "Resilience through fault isolation: the AI-backed step cannot cascade failures, and services are decoupled via a queue and their own databases."
- *Where is it implemented / demonstrated?* Circuit breaker on ingestion→extraction (fallback to `EXTRACTION_PENDING`); Kafka between validation and posting; database-per-service.

### 3. Synchronous vs. Asynchronous communication
**Plain:**
- **Synchronous** = the caller sends a request and **waits** for the reply before continuing (like a phone call). Use when you need the answer *now*. Examples: REST, gRPC.
- **Asynchronous** = the caller sends a message and **moves on**; the receiver handles it later (like email). Use when the work can happen later or you want the two sides decoupled. Example: a message queue.
**In our app:** ingestion→extraction (gRPC) and ingestion→validation (REST) are **sync** (need the answer to continue). validation→posting is **async** via Kafka (posting can be slow/down without blocking).
**Q&A:**
- *Why async for validation→posting?* Decoupling + durability: the message waits safely in Kafka; posting can restart and catch up; validation never blocks.

### 4. REST
**Plain:** REST is a style of API over plain HTTP. You act on "resources" using HTTP methods: **GET** (read), **POST** (create), **PUT/PATCH** (update), **DELETE**. Data is usually JSON. It's universal, human-readable, easy to test with a browser/curl.
**In our app:** the client uploads via `POST /documents`; ingestion→validation is `POST /validate`; status is `GET /documents/{id}`.
**Q&A:**
- *Why REST at the edge?* Simple, universal, works from a browser/curl; good for the public upload API.
- *Why not REST everywhere?* Internally gRPC is faster and strictly typed (next topic).

### 5. gRPC + Protocol Buffers
**Plain:** **gRPC** lets one program call a function inside another program over the network as if it were local ("Remote Procedure Call"). Both sides must agree on the exact function, inputs, and outputs — that agreement is written in a **`.proto`** file using **Protocol Buffers (protobuf)**. A compiler (`protoc`) generates the client + server code from it. gRPC sends compact **binary** data over **HTTP/2**, so it's faster and smaller than JSON/REST, and the types are checked at compile time.
**In our app:** `document.proto` defines `Extract(DocumentRequest) → ExtractionResult`. extraction-service implements it (server); ingestion-service calls it (client via a generated "stub"). Ports: gRPC on 9090.
**Q&A:**
- *REST vs gRPC — when which?* REST for external/simple/human-facing; gRPC for internal, high-frequency, low-latency calls needing a strict contract.
- *What's the `.proto` file?* The shared contract: the function signature + message shapes both sides generate code from.
- *What are the `= 1, = 2` in the proto?* Field tag numbers used in the binary encoding; they must stay stable, they're not values.

### 6. Message Queue / Apache Kafka
**Plain:** A **message queue** is a middleman that stores messages so a **producer** can drop a message and a **consumer** can pick it up later. This decouples them. **Kafka** is a durable, high-throughput queue (technically a distributed log).
Key terms:
- **Topic** = a named channel of messages (ours: `doc.validated`).
- **Producer** = sends messages (validation-service).
- **Consumer** = reads messages (posting-service).
- **Partition** = a topic is split into partitions for parallelism.
- **Consumer group** = a set of consumers sharing the work of a topic; Kafka tracks progress per group.
- **Offset** = the position/bookmark of how far a consumer has read; "committing" the offset = marking messages as processed.
- **At-least-once delivery** = a message is guaranteed to be processed at least once (may be redelivered on failure) — so consumers must be **idempotent** (processing twice = same result).
- **Dead-letter topic (DLT)** = where messages go after repeatedly failing, so they aren't lost and don't block others.
- **KRaft mode** = newer Kafka that manages itself without a separate **ZooKeeper** service (simpler).
**In our app:** validation publishes to `doc.validated`; posting consumes it with a consumer group, **manual offset commit** (commits only after a successful write = at-least-once), **idempotent upsert** (documentId is the primary key), retries **3 times** then routes to **`doc.validated-dlt`**. Kafka runs in **KRaft** mode (no ZooKeeper).
**Q&A:**
- *Producer + consumer working?* validation = producer, posting = consumer; show a posted record appearing after upload.
- *What if posting is down?* The message stays in Kafka; when posting restarts it consumes and writes it — nothing lost. (Great live demo.)
- *What's the dead-letter topic for?* Messages that keep failing go there after 3 attempts instead of blocking the queue.

### 7. API Gateway
**Plain:** An **API Gateway** is a single front door that all external traffic enters through; it routes each request to the right internal service. Benefits: one entry point, central routing/security, internal services aren't exposed directly.
**In our app:** a **Kubernetes Ingress** (NGINX) is the gateway — external `/api/...` routes only to ingestion-service; extraction/validation/posting are internal-only.
**Q&A:**
- *What does your gateway do?* Single entry point; routes external requests to ingestion; keeps the other services private.

### 8. Service Registry / Service Discovery
**Plain:** In a cluster, service instances get new IP addresses when they restart/scale. A **service registry** lets services find each other by **name** instead of a fixed IP. **Service discovery** = looking up where a service currently lives.
**In our app:** we use **Kubernetes DNS** — services call each other by name (`extraction-service:9090`, `kafka:9092`, `validation-service:8082`). Kubernetes resolves the name to the current healthy pods.
**Q&A:**
- *How do services find each other?* By Kubernetes DNS name, never hard-coded IPs; Kubernetes maps the name to live pods behind a Service.

### 9. Circuit Breaker (+ timeout, retry, fallback)
**Plain:** A **circuit breaker** protects a caller from a failing dependency, like an electrical breaker. It has three states:
- **CLOSED** = normal, calls flow through.
- **OPEN** = too many recent failures, so it **stops calling** the dependency and immediately returns a **fallback** (fast-fail, gives the dependency time to recover).
- **HALF-OPEN** = after a wait, it lets a few trial calls through; if they succeed it closes again, if they fail it reopens.
Related patterns: **timeout** (give up on a call that takes too long), **retry** (try again a bounded number of times), **fallback** (a safe default response when the call fails).
**In our app (resilience4j, on ingestion→extraction):** window of **10 calls**, opens at **≥50% failures**, stays **OPEN 10s**, then **3 half-open** trial calls. Each call also has a **deadline/timeout** (2s default; 15s when using the slower real AI). **Fallback** = mark the document `EXTRACTION_PENDING`. Extraction itself adds timeout + bounded **retry** around the AI HTTP call.
**Q&A (the brief explicitly wants threshold/timeout/reset):**
- *Threshold?* 50% failure rate over the last 10 calls.
- *Timeout?* 2-second per-call deadline (counts as a failure if exceeded).
- *Reset/wait time?* Stays open 10s, then 3 half-open trial calls decide whether to close.
- *What does the user see when open?* Status `EXTRACTION_PENDING` (the fallback) instead of a hung request.

### 10. Docker
**Plain:**
- A **container** is a lightweight, isolated package of your app + everything it needs to run (runtime, libraries), so it runs the same anywhere. Lighter than a full virtual machine because it shares the host OS kernel.
- An **image** is the read-only blueprint; a **container** is a running instance of an image.
- A **Dockerfile** is the recipe to build an image. Images are built in **layers** (each instruction = a cached layer).
- **Multi-stage build** = use a big "build" image to compile, then copy only the result into a small "runtime" image → small, secure final image.
- **Base image** = the starting image you build on; choose the smallest that still works.
- **Docker Compose** = a tool to run many containers together locally with one command, defined in `docker-compose.yml`.
- **Registry** (e.g. Docker Hub) = where you push/pull images; reference them by **tag** (version).
**In our app:**
- Each service has a **multi-stage Dockerfile**: build on `maven:3.9-eclipse-temurin-21` (full JDK needed to compile + run protoc), runtime on `eclipse-temurin:21-jre-alpine` (JRE-only, tiny, non-root). ~180 MB vs ~600 MB.
- **`docker compose up --build`** starts all 4 services + 4 PostgreSQL + Kafka with **health-based start order** (`depends_on` + healthchecks), a shared **network** (DNS by service name), **named volumes** (data persists), and a **`.env`** file for config.
- Images pushed to Docker Hub with **explicit version tags** (`:1.0.0`), **never `latest`** (so deploys are reproducible), and the K8s manifests reference the same tag.
- **Base-image justification:** JDK for build (compiler + protoc), JRE-only Alpine for runtime (smaller attack surface, ~200 MB smaller than Debian).
**Before/after Docker (brief wants this):** Without Docker you manually install JDK, Maven, 4× PostgreSQL, Kafka on every machine and start them in the right order (~70 min, "works on my machine" problems). With Docker it's one command (~10 min), identical everywhere.
**Q&A:**
- *Image vs container?* Image = blueprint; container = running instance.
- *Why multi-stage?* Ship only the JRE + jar, not the compiler/Maven/source → small, secure.
- *Why not `latest` tag?* `latest` is ambiguous and changes; version tags make deployments reproducible and match Compose↔Kubernetes.
- *What does Compose solve?* Dependencies, start order (health checks), networking, and one-command startup.

### 11. Kubernetes (K8s)
**Plain:** Kubernetes is a system that runs and manages containers across machines. You tell it the **desired state** ("I want 2 copies of ingestion running") and it continuously makes reality match — restarting/replacing failed ones (**self-healing**). Core objects:
- **Pod** = the smallest unit; wraps one (or few) containers.
- **Deployment** = declares how many pod copies (replicas) you want and their template; manages updates.
- **ReplicaSet** = the thing a Deployment uses under the hood to keep the desired number of pods running.
- **Service** = a stable name/address in front of a set of pods (load-balances across them).
- **Ingress** = routes external HTTP traffic into Services (our API gateway).
- **ConfigMap** = non-secret configuration (e.g. which AI provider).
- **Secret** = sensitive configuration (DB passwords, API keys).
- **PersistentVolumeClaim (PVC)** = a request for durable storage so data survives pod restarts.
- **Namespace** = a logical grouping/partition of objects (ours: `documind`).
- **Probes:** **liveness** (is the app alive? if not, restart it) and **readiness** (is it ready for traffic? if not, don't route to it yet).
- **Resource requests/limits** = guaranteed minimum / hard maximum CPU & memory per container.
- **kubectl** = the command-line tool; **kustomize** (`kubectl apply -k`) applies a whole folder of manifests.
**In our app:** Deployment + Service per service; **ingestion runs 2 replicas** (for the self-healing demo); ConfigMaps for settings; Secrets for DB + AI creds; PVCs for all 4 DBs + Kafka; liveness/readiness probes on every service; resource requests/limits everywhere; NGINX Ingress; K8s DNS; applied via kustomize/`deploy.sh`; images referenced by version tag.
**Self-healing demo (brief wants this):** `kubectl get pods -w`, delete an ingestion pod, watch the ReplicaSet create a replacement to restore the desired count (2) while requests still succeed via the surviving pod.
**Q&A:**
- *What makes self-healing work?* The Deployment's ReplicaSet constantly compares actual vs desired replica count; if a pod dies it creates a new one from the same template.
- *Liveness vs readiness?* Liveness → restart if the app is stuck; readiness → hold traffic until the app (and its DB) are ready.
- *ConfigMap vs Secret?* Both inject config; Secret is for sensitive values (passwords, keys).
- *Why ≥2 replicas?* So one can die and the service stays available while a replacement spins up.

### 12. Databases & persistence
**Plain:** Each service stores its data in its own PostgreSQL database. In Kubernetes, a database pod could restart and lose in-memory data; a **PVC** gives it durable disk so data survives restarts.
**In our app:** `ingestion_db`, `extraction_db`, `validation_db`, `posting_db`, each PVC-backed; Kafka also has a PVC so messages survive restarts.
**Q&A:** *Where's the persistence?* PVCs for every database and Kafka.

### 13. Spring Boot & implementation basics
**Plain:** **Spring Boot** is a Java framework that makes it quick to build a service with sensible defaults (an embedded web server, dependency injection, database access). **Dependency injection** = the framework creates and wires objects for you. **Spring Data JPA** maps Java classes to database tables. **Actuator** adds ready-made endpoints like `/actuator/health`.
**In our app:** all four services are Spring Boot 3 / Java 21; health via Actuator; JPA for persistence; `@Async` in ingestion runs the pipeline in the background so the upload returns immediately (202 Accepted).
**Q&A:** *How does upload return instantly?* The controller saves `RECEIVED`, returns 202, and the pipeline runs on a background thread (`@Async`).

### 14. The AI integration (our specific feature)
**Plain:** Extraction calls a Large Language Model (LLM) to read the document and return fields as JSON. We made it **provider-agnostic**: a **mock** (canned, no credentials — demo safety net), **SAP AI Core** (enterprise, OAuth2 login), or any **OpenAI-compatible** endpoint (e.g. Groq). Switching is **config only, no code change**. **OAuth2 client-credentials** = the service logs in with an id+secret to get a temporary access token.
**In our app:** chosen by `AI_PROVIDER` + `AI_MOCK`; a hardened prompt asks for exact field names; responses are cleaned (strip markdown fences) and **normalized** (map `Vendor`→`vendor`, `TotalDue`→`amount`) because real LLMs are inconsistent.
**Q&A:** *Why a mock?* Vendor independence + a deterministic demo that works with no credentials/network.

### 15. The three architecture decisions (brief wants ≥3)
1. **Database-per-service** — independence, no shared-schema coupling.
2. **gRPC internally, REST at the edge** — typed/fast inside, simple/universal outside.
3. **Async Kafka queue for validation→posting** — decoupling, durability, replay.
(Plus: circuit breaker on the AI path; versioned images.)

---

## PART C — Rapid-fire likely questions
- **Name your 4 services and each one's single responsibility.** (See Part A table.)
- **Which 2 architectural components did you use?** We actually did all four: API Gateway (Ingress), Service Registry (K8s DNS), Message Queue (Kafka), Circuit Breaker (resilience4j).
- **Show the circuit breaker tripping.** Stop extraction → upload → status `EXTRACTION_PENDING` + breaker OPEN → restart → recovers. Threshold 50%/10 calls, 2s timeout, 10s reset, 3 half-open.
- **Show self-healing.** Delete an ingestion pod → ReplicaSet recreates it → requests keep succeeding (2 replicas).
- **Why gRPC for one hop and REST for another and Kafka for another?** Latency/typing vs simplicity vs decoupling/durability (Part B 3–6).
- **What happens if extraction / validation / posting is down?** Extraction down → circuit breaker fallback. Validation rejects → `VALIDATION_FAILED`, nothing published. Posting down → message waits in Kafka, consumed on recovery; repeated failures → dead-letter topic.
- **Why database-per-service / PVCs / version tags / probes / 2 replicas?** (Parts B 1, 11, 12.)
- **Before vs after Docker?** ~70 min manual multi-step setup vs one command, reproducible everywhere.

---

## PART D — Live demo run sheet (suggested order)
1. Open the test console (**http://localhost:18080/**), paste an invoice → watch the **live pipeline** turn all green → **POSTED** (covers services + REST + gRPC + Kafka + DB-per-service).
2. Paste a non-invoice → **VALIDATION_FAILED** (business-rule gate; nothing published).
3. **Circuit breaker:** stop extraction, upload → **EXTRACTION_PENDING** + breaker OPEN; restart → recovers.
4. **Self-healing (on the cluster):** `kubectl get pods -w`, delete an ingestion pod, show it restored.
5. Point to the **workflow diagram** and the **deep-dive doc** for architecture questions.
