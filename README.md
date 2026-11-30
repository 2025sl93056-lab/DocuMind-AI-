# DocuMind AI

**An AI-powered microservices platform that ingests business documents, extracts key fields using SAP AI Core, validates them against business rules, and posts clean records to downstream systems — eliminating manual data entry and reducing document-processing turnaround.**

> Scalable Services Assignment 2 — a microservices application demonstrating resilient, event-driven document processing on Docker and Kubernetes.

---

## Table of contents
- [Overview](#overview)
- [Core principle](#core-principle)
- [Architecture](#architecture)
- [Services](#services)
- [Inter-service communication](#inter-service-communication)
- [Architectural components](#architectural-components)
- [Tech stack](#tech-stack)
- [Repository structure](#repository-structure)
- [Prerequisites](#prerequisites)
- [Configuration](#configuration)
- [Run locally with Docker Compose](#run-locally-with-docker-compose)
- [Deploy on Kubernetes](#deploy-on-kubernetes)
- [API reference](#api-reference)
- [Failure demonstrations](#failure-demonstrations)
- [Why Docker — before & after](#why-docker--before--after)
- [Architecture decisions](#architecture-decisions)

---

## Overview

Enterprises receive high volumes of unstructured business documents (invoices, forms, contracts) that still require slow, error-prone manual data entry. A tightly coupled extraction system is hard to scale and fails whenever the AI model is slow or unavailable.

**DocuMind AI** solves this with four independently deployable microservices that move a document through a pipeline:

```
upload → extract (SAP AI Core / OpenAI-compatible) → validate (business rules) → post (final record)
```

Each service has a single responsibility and its own database, the services communicate through a mix of REST, gRPC and an asynchronous message queue, and the AI-backed stage is protected by a circuit breaker so a slow or failing model never collapses the pipeline.

---

## Core principle

**Resilience / fault isolation.**

- **Why it matters:** SAP AI Core inference calls are latency-prone and can fail or throttle; the business pipeline must degrade gracefully rather than cascade into a full outage.
- **Where it is implemented:** a resilience4j **circuit breaker + timeout** on the `ingestion → extraction` call, a **timeout + retry** on the `extraction → SAP AI Core` call, and an **asynchronous Kafka queue** so final posting is never blocked by upstream failures.
- **How it is demonstrated:** killing the `extraction-service` pod opens the breaker, ingestion returns an `EXTRACTION_PENDING` fallback, and restarting the service closes the breaker and resumes normal flow.

---

## Architecture

```
                         ┌──────────────────────┐
        REST (upload)     │   Ingress / Gateway   │
  Client ───────────────▶ │   (NGINX, k8s only)   │
                         └──────────┬────────────┘
                                    │ REST
                                    ▼
                        ┌───────────────────────┐   gRPC + circuit breaker
                        │   ingestion-service    │──────────────────────────┐
                        │  (orchestrator, 2 pods)│                          ▼
                        │  Postgres: ingestion   │           ┌──────────────────────────┐
                        └───────────┬────────────┘           │    extraction-service     │
                                    │ REST                   │    Postgres: extraction   │
                                    ▼                        └────────────┬─────────────┘
                        ┌───────────────────────┐                         │ REST + OAuth2
                        │   validation-service   │                         ▼
                        │  Postgres: validation  │             ┌───────────────────────┐
                        └───────────┬────────────┘             │      SAP AI Core       │
                                    │ publish                  │  (or OpenAI-compat.)   │
                                    │ doc.validated            └───────────────────────┘
                                    ▼
                             ┌────────────┐
                             │   Kafka    │  (KRaft, PVC-backed)
                             │  (KRaft)   │
                             └─────┬──────┘
                                   │ consume doc.validated
                                   ▼
                        ┌───────────────────────┐
                        │    posting-service     │
                        │   Postgres: posting    │
                        └───────────────────────┘
```

**Service Registry:** In Kubernetes, services reach each other by DNS name (e.g. `extraction-service:9090`, `kafka:9092`) — no hardcoded IPs. This is Kubernetes built-in Service Registry.

---

## Services

| # | Service | Responsibility | Tech stack | Own data store | Key endpoints |
|---|---------|----------------|------------|----------------|---------------|
| 1 | **ingestion-service** | Accept document uploads, orchestrate the pipeline, track status | Spring Boot 3 / Java 21 | PostgreSQL (`ingestion_db`) | `POST /documents`, `GET /documents/{id}`, `GET /actuator/health` |
| 2 | **extraction-service** | Call SAP AI Core (or OpenAI-compatible fallback) to extract fields | Spring Boot 3 | PostgreSQL (`extraction_db`) | gRPC `Extract(DocumentRequest)`, `GET /actuator/health` |
| 3 | **validation-service** | Apply business rules; publish `doc.validated` to Kafka on pass | Spring Boot 3 | PostgreSQL (`validation_db`) | `POST /validate`, `GET /actuator/health` |
| 4 | **posting-service** | Consume `doc.validated` from Kafka; write final record | Spring Boot 3 | PostgreSQL (`posting_db`) | `GET /postings/{id}`, `GET /actuator/health` |

Every service has a single responsibility, its own data store, a documented API and a `/actuator/health` endpoint with separate liveness and readiness groups.

---

## Inter-service communication

| From → To | Style | Sync/Async | Why this choice | Behaviour on failure |
|-----------|-------|------------|-----------------|----------------------|
| Client → ingestion | REST | sync | External, human-debuggable API exposed through the gateway | 4xx/5xx returned to client |
| ingestion → extraction | **gRPC** | sync | Internal hot path; strongly-typed contract (`.proto`), compact binary framing, low latency | **Circuit breaker** opens → fallback marks doc `EXTRACTION_PENDING` |
| extraction → SAP AI Core | REST (HTTPS/OAuth2) | sync | AI Core inference endpoint is REST; OAuth2 token-based auth | **Timeout + retry**; exhaustion surfaces to ingestion's breaker |
| ingestion → validation | **REST** | sync | Simple request/response; validation needs extracted fields immediately | Retry, then surface error to client |
| validation → posting | **Kafka** (async queue) | async | `doc.validated` event; posting can happen later; full decoupling; at-least-once + DLT | Message persists in Kafka until posting recovers; DLT catches poison pills |

---

## Architectural components

| Component | Tool | Role in DocuMind AI |
|-----------|------|---------------------|
| **Circuit Breaker** | resilience4j | Protects `ingestion → extraction`; opens on failures; serves `EXTRACTION_PENDING` fallback |
| **Message Queue** | Apache Kafka (KRaft) | `validation-service` publishes `doc.validated`; `posting-service` consumes with at-least-once + manual ack + DLT |
| **API Gateway** | Kubernetes Ingress (NGINX) | Single entry point; routes `/api/…` to the ingestion service |
| **Service Registry** | Kubernetes DNS | Services resolve each other by name inside the cluster — no hardcoded IPs |

**Circuit-breaker configuration:** sliding window `10` calls · failure-rate threshold `50%` · call timeout `2s` · wait-in-open (reset) `10s` · half-open trial calls `3`.

---

## Tech stack

| Concern | Technology |
|---------|-----------|
| Language / runtime | Java 21, Spring Boot 3 |
| Resilience | resilience4j (circuit breaker, timeout, retry) |
| Messaging | Apache Kafka 3.8 (KRaft — no ZooKeeper) |
| RPC | gRPC + Protocol Buffers |
| Databases | PostgreSQL 16 (one instance per service) |
| AI | SAP AI Core (OAuth2 inference) or any OpenAI-compatible endpoint |
| Containerisation | Docker (multi-stage builds), Docker Compose v2 |
| Orchestration | Kubernetes — Deployments, Services, ConfigMaps, Secrets, PVCs, Ingress, liveness/readiness probes |
| Image registry | Docker Hub (versioned tags — never `latest`) |

---

## Repository structure

```
DocuMind-AI-/
├── ingestion-service/          # Spring Boot source + Dockerfile
├── extraction-service/         # Spring Boot source + Dockerfile (SAP AI Core client)
├── validation-service/         # Spring Boot source + Dockerfile
├── posting-service/            # Spring Boot source + Dockerfile
├── proto/
│   └── document.proto          # Shared gRPC contract (source of truth)
├── k8s/
│   ├── namespace.yaml          # documind namespace
│   ├── kustomization.yaml      # kubectl apply -k k8s/  ← single entry point
│   ├── secrets.example.yaml    # template — copy to secrets.yaml, never commit
│   ├── postgres/               # PVC + Deployment + Service for all 4 DBs
│   ├── kafka/                  # Kafka KRaft Deployment + Service + PVC
│   ├── ingestion/              # Deployment (2 replicas), Service, ConfigMap, Ingress
│   ├── extraction/             # Deployment, Service, ConfigMap, Secret (AI creds)
│   ├── validation/             # Deployment, Service, ConfigMap
│   └── posting/                # Deployment, Service, ConfigMap
├── Dockerfile.template         # Canonical multi-stage build template (M4)
├── docker-compose.yml          # Full stack — 4 services + 4 DBs + Kafka
├── .env.example                # Sample environment configuration
├── deploy.sh                   # One-command cluster deploy script
└── README.md
```

---

## Prerequisites

- Docker 24+ and Docker Compose v2
- (For Kubernetes) `kubectl` and a local cluster:
  - [minikube](https://minikube.sigs.k8s.io/): `minikube start && minikube addons enable ingress`
  - [kind](https://kind.sigs.k8s.io/): with the NGINX Ingress controller
- A [Docker Hub](https://hub.docker.com/) account to push images
- Access to a deployed **SAP AI Core** model (optional — `AI_PROVIDER=mock` skips it)

---

## Configuration

Copy `.env.example` to `.env` and fill in the values:

```bash
cp .env.example .env
# edit .env
```

Key variables:

```dotenv
# AI provider — mock (default, safe for demos), aicore, or openai-compatible
AI_PROVIDER=mock
AI_MOCK=true

# PostgreSQL — shared user/password for all 4 instances
POSTGRES_USER=documind
POSTGRES_PASSWORD=<change-me>

# Kafka (KRaft)
KAFKA_BOOTSTRAP_SERVERS=kafka:9092
KAFKA_TOPIC=doc.validated
KAFKA_GROUP_ID=posting-service-group
KAFKA_DLT_TOPIC=doc.validated-dlt

# Circuit breaker (ingestion → extraction)
CB_SLIDING_WINDOW=10
CB_FAILURE_RATE=50
CB_CALL_TIMEOUT_MS=2000
CB_WAIT_IN_OPEN_MS=10000
```

> Secrets (`AICORE_CLIENT_SECRET`, DB and Kafka passwords) must never be committed. In Kubernetes they are provided via `Secret` objects — see `k8s/secrets.example.yaml`.

---

## Run locally with Docker Compose

Bring up the entire application — all four services, their databases and Kafka — with one command:

```bash
cp .env.example .env     # then edit .env (AI_PROVIDER=mock for a quick start)
docker compose up --build
```

Compose starts containers in health-check-gated dependency order:

1. All four PostgreSQL databases become healthy
2. Kafka (KRaft) starts and passes its topic-list health check
3. `kafka-init` creates the `doc.validated` and `doc.validated-dlt` topics
4. Application services start once their DB and (where needed) Kafka are healthy

Once up:

```bash
# Upload a document
curl -F "file=@sample-invoice.pdf" http://localhost:8080/documents

# Check its processing status
curl http://localhost:8080/documents/{id}

# View the final posted record
curl http://localhost:8083/postings/{id}
```

Tear everything down (including volumes):

```bash
docker compose down -v
```

---

## Deploy on Kubernetes

### Step 1 — Build and push images

```bash
export DOCKERHUB_USERNAME=your-hub-username

for svc in ingestion extraction validation posting; do
  docker build -t ${DOCKERHUB_USERNAME}/${svc}-service:1.0.0 ./${svc}-service
  docker push  ${DOCKERHUB_USERNAME}/${svc}-service:1.0.0
done
```

The same `1.0.0` tags are referenced in every manifest under `k8s/` — never `latest` (K8s-9).

### Step 2 — Create secrets

```bash
cp k8s/secrets.example.yaml k8s/secrets.yaml
# Edit k8s/secrets.yaml and fill in real DB passwords
```

### Step 3 — Deploy everything

```bash
DOCKERHUB_USERNAME=your-hub-username ./deploy.sh
```

`deploy.sh` patches image refs, applies all manifests via kustomize in dependency order, and waits for every Deployment to roll out.

**Or apply manually:**

```bash
kubectl apply -k k8s/
kubectl get pods -n documind -w
```

### Step 4 — Verify

```bash
kubectl get pods,svc,ingress -n documind

# Hit the ingestion endpoint via the Ingress (minikube)
curl -F "file=@sample-invoice.pdf" http://$(minikube ip)/api/documents
```

**What is deployed:**
- Namespace `documind`
- Deployment + Service per application service
- **2 replicas** for `ingestion-service` (self-healing target, K8s-2)
- ConfigMaps for non-secret settings per service (K8s-3)
- `db-secret` Secret for all PostgreSQL credentials (K8s-5)
- `extraction-secret` for AI Core credentials (K8s-4)
- **Liveness + readiness probes** backed by `/actuator/health/liveness` and `/actuator/health/readiness` (K8s-6)
- **Resource requests/limits** on every container (K8s-7)
- **PersistentVolumeClaims** so all database and Kafka data survive pod restarts (K8s-8)
- NGINX Ingress routing external traffic to `ingestion-service` (K8s API Gateway, P1-7)
- Kubernetes DNS as Service Registry — services resolve by name, e.g. `kafka:9092`, `extraction-service:9090` (P1-8)

---

## API reference

| Service | Method | Endpoint | Description |
|---------|--------|----------|-------------|
| ingestion | `POST` | `/documents` | Upload a document and start the pipeline |
| ingestion | `GET` | `/documents/{id}` | Get the document's processing status |
| extraction | gRPC | `Extract(DocumentRequest)` | Extract fields via SAP AI Core |
| validation | `POST` | `/validate` | Apply business rules; emit `doc.validated` on pass |
| posting | `GET` | `/postings/{id}` | Retrieve the final posted record |
| all | `GET` | `/actuator/health` | Combined health check |
| all | `GET` | `/actuator/health/liveness` | Liveness probe (K8s) |
| all | `GET` | `/actuator/health/readiness` | Readiness probe (K8s) |

---

## Failure demonstrations

### (a) Circuit breaker — ingestion → extraction

```bash
# 1. System healthy — document flows to POSTED
curl -F "file=@sample-invoice.pdf" http://localhost:8080/documents

# 2. Scale down extraction to simulate failure
kubectl scale deploy/extraction-service --replicas=0 -n documind

# 3. Send requests — after the failure-rate threshold the breaker opens
#    Response status changes to EXTRACTION_PENDING (fallback activated)
for i in {1..12}; do
  curl -s -F "file=@sample-invoice.pdf" http://$(minikube ip)/api/documents | jq .status
done

# 4. Restore extraction — breaker moves to half-open, then closes
kubectl scale deploy/extraction-service --replicas=1 -n documind
```

**Threshold:** 50% failure rate over a 10-call sliding window · call timeout 2s · wait in open state 10s · 3 half-open trial calls.

---

### (b) Kubernetes self-healing — ReplicaSet restores a deleted pod

```bash
# Terminal 1: watch pod events in real time
kubectl get pods -n documind -w

# Terminal 2: delete one of the two ingestion replicas
kubectl delete pod -n documind -l app=ingestion-service --field-selector=... 
# or by name:
kubectl delete pod <ingestion-pod-name> -n documind
```

**What happens:** The Deployment's ReplicaSet continuously reconciles actual vs. desired replica count. The moment a pod is deleted the ReplicaSet schedules a replacement immediately. Because `ingestion-service` runs **2 replicas** behind a Kubernetes Service, the surviving pod continues to handle requests while the replacement starts up — zero downtime for the client.

The `/actuator/health/readiness` probe ensures the new pod only receives traffic once Spring Boot has finished its startup sequence and the database connection pool is ready.

---

## Why Docker — before & after

| Aspect | Without Docker | With Docker |
|--------|----------------|-------------|
| **Environment setup** | Install JDK 21, Maven 3.9, 4× PostgreSQL, Kafka — manually on every machine | Everything baked into the image; `docker compose up --build` |
| **Setup time** | ~45–60 min (first time, including version conflicts) | ~5–8 min (image pull + build) |
| **Dependency conflicts** | Each service may need different library versions on the same host | Each service is fully isolated in its own container |
| **Start order** | Start each process manually in the correct order | Compose health-checks enforce the right order automatically |
| **Environment consistency** | "Works on my machine" — JDK patch versions differ | Same OCI image runs in Compose and in Kubernetes |
| **Deployment** | Multiple manual steps per machine | `docker compose up --build` or `./deploy.sh` |
| **Teardown** | Stop each process, clean up data directories manually | `docker compose down -v` removes containers and volumes |
| **Reproducibility** | Varies by OS and installed versions | Deterministic: pinned base images (`postgres:16-alpine`, `apache/kafka:3.8.0`) |

---

## Architecture decisions

### D1 — Database per service
Each of the four services owns its own PostgreSQL instance. This enforces service boundaries — no service can query another service's database directly — and allows each schema to evolve independently. The trade-off is that cross-service queries require an API call rather than a SQL join.

### D2 — Kafka over synchronous queue for validation → posting
Posting a final record does not need to block validation. Using Kafka makes the pipeline resilient: if `posting-service` is down, the `doc.validated` message persists in the topic and is consumed when it recovers. At-least-once delivery with manual offset commit and a Dead Letter Topic (`doc.validated-dlt`) ensure no message is silently lost.

### D3 — gRPC for ingestion → extraction
The extraction call is on the hot path — it blocks the client's upload request until fields are returned. gRPC provides a strongly-typed contract (`.proto` shared across both services), compact binary framing, and built-in streaming support for future batching. The circuit breaker wraps this call so a slow extraction service does not propagate latency back to the client.

### D4 — Versioned Docker images (never `latest`)
All images are pushed with explicit `<user>/service:1.0.0` tags and K8s manifests reference the same tags. Using `latest` in Kubernetes would cause unpredictable rollouts when a new image is pushed to the registry — a pod restart could silently pick up a different image. Pinned tags make every deploy reproducible and auditable.

---

*Academic project — BITS Pilani WILP, Scalable Services Assignment 2.*
