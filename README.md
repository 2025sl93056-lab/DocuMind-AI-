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

---

## Overview

Enterprises receive high volumes of unstructured business documents (invoices, forms, contracts) that still require slow, error-prone manual data entry. A tightly coupled extraction system is hard to scale and fails whenever the AI model is slow or unavailable.

**DocuMind AI** solves this with four independently deployable microservices that move a document through a pipeline:

```
upload → extract (SAP AI Core) → validate (business rules) → post (final record)
```

Each service has a single responsibility and its own database, the services communicate through a mix of REST, gRPC and an asynchronous message queue, and the AI-backed stage is protected by a circuit breaker so a slow or failing model never collapses the pipeline.

---

## Core principle

**Resilience / fault isolation.**

- **Why it matters:** SAP AI Core inference calls are latency-prone and can fail or throttle; the business pipeline must degrade gracefully rather than cascade into a full outage.
- **Where it is implemented:** a resilience4j **circuit breaker + timeout** on the `ingestion → extraction` call, a **timeout + retry** on the `extraction → SAP AI Core` call, and an **asynchronous queue** so final posting is never blocked by upstream failures.
- **How it is demonstrated:** killing the `extraction-service` pod opens the breaker, ingestion returns an `EXTRACTION_PENDING` fallback, and restarting the service closes the breaker and resumes normal flow.

---

## Architecture

```
                         ┌──────────────────────┐
        REST (upload)     │   Ingress / Gateway   │
  Client ───────────────▶ │     (NGINX, k8s)      │
                         └──────────┬───────────┘
                                    │ REST
                                    ▼
                        ┌───────────────────────┐   gRPC (circuit breaker)
                        │   ingestion-service    │──────────────────────────────┐
                        │ (orchestrator, 2 pods) │                                ▼
                        │   Postgres: ingestion  │                   ┌────────────────────────┐
                        └───────────┬────────────┘                   │   extraction-service    │
                                    │ REST                           │  Postgres: extraction   │
                                    ▼                                └───────────┬────────────┘
                        ┌───────────────────────┐                                │ REST + OAuth2
                        │   validation-service   │                                ▼
                        │  Postgres: validation  │                   ┌────────────────────────┐
                        └───────────┬────────────┘                   │       SAP AI Core       │
                                    │ publish doc.validated          │   (deployed model)      │
                                    ▼                                └────────────────────────┘
                              ┌───────────┐
                              │ RabbitMQ  │
                              └─────┬─────┘
                                    │ consume
                                    ▼
                        ┌───────────────────────┐
                        │    posting-service     │
                        │   Postgres: posting    │
                        └───────────────────────┘
```

---

## Services

| # | Service | Responsibility | Tech stack | Own data store | Key endpoints |
|---|---------|----------------|------------|----------------|---------------|
| 1 | **ingestion-service** | Accept document uploads, orchestrate the pipeline, track status | Spring Boot 3 / Java 21 | PostgreSQL (`ingestion_db`) | `POST /documents`, `GET /documents/{id}`, `GET /actuator/health` |
| 2 | **extraction-service** | Call SAP AI Core to extract fields from a document | Spring Boot 3 | PostgreSQL (`extraction_db`) | gRPC `Extract(DocumentRequest)`, `GET /actuator/health` |
| 3 | **validation-service** | Apply business rules, emit `doc.validated` | Spring Boot 3 | PostgreSQL (`validation_db`) | `POST /validate`, `GET /actuator/health` |
| 4 | **posting-service** | Consume `doc.validated`, post the final record | Spring Boot 3 | PostgreSQL (`posting_db`) | `GET /postings/{id}`, `GET /actuator/health` |

Every service has a single responsibility, its own data store, a documented API and a `/actuator/health` endpoint (with liveness/readiness groups).

---

## Inter-service communication

| From → To | Style | Sync/Async | Why this choice | Behaviour on failure |
|-----------|-------|------------|-----------------|----------------------|
| Client → ingestion | REST | sync | External, human-debuggable API exposed through the gateway | 4xx/5xx returned to client |
| ingestion → extraction | **gRPC** | sync | Internal hot path; strongly-typed contract and compact binary transfer; low latency before the next step | **Circuit breaker** opens → fallback marks doc `EXTRACTION_PENDING` |
| extraction → SAP AI Core | REST (HTTPS) | sync | AI Core inference endpoint is REST/OAuth2 | **Timeout + retry**; on exhaustion the error surfaces to ingestion's breaker |
| ingestion → validation | **REST** | sync | Simple request/response; validation needs extracted fields immediately | Retry, then surface error to client |
| validation → posting | **Queue (RabbitMQ)** | async | `doc.validated` event; posting can happen later; keeps services decoupled | Message persists in queue until posting recovers |

---

## Architectural components

| Component | Tool | Role in DocuMind AI |
|-----------|------|---------------------|
| **Circuit Breaker** | resilience4j | Protects `ingestion → extraction`; opens on failures and serves a fallback |
| **Message Queue** | RabbitMQ | `validation-service` produces `doc.validated`; `posting-service` consumes it |
| **API Gateway** | Kubernetes Ingress (NGINX) | Single entry point routing external traffic to the ingestion service |
| **Service Registry** | Kubernetes DNS | Services resolve each other by name (e.g. `extraction-service:9090`), not by IP |

**Circuit-breaker configuration:** sliding window `10` calls · failure-rate threshold `50%` · call timeout `2s` · wait in open state (reset) `10s` · half-open trial calls `3`.

---

## Tech stack

- **Language/runtime:** Java 21, Spring Boot 3
- **Resilience:** resilience4j (circuit breaker, timeout, retry)
- **Messaging:** RabbitMQ
- **RPC:** gRPC + Protocol Buffers
- **Databases:** PostgreSQL (one instance per service)
- **AI:** SAP AI Core (deployed model inference via OAuth2)
- **Containerisation:** Docker (multi-stage builds), Docker Compose
- **Orchestration:** Kubernetes (Deployments, Services, ConfigMaps, Secrets, PVCs, Ingress, probes)

---

## Repository structure

```
DocuMind-AI-/
├── ingestion-service/          # Spring Boot source + Dockerfile
├── extraction-service/         # Spring Boot source + Dockerfile (SAP AI Core client)
├── validation-service/         # Spring Boot source + Dockerfile
├── posting-service/            # Spring Boot source + Dockerfile
├── proto/
│   └── document.proto          # Shared gRPC contract
├── k8s/
│   ├── ingestion/              # Deployment (2 replicas), Service, ConfigMap, Ingress
│   ├── extraction/             # Deployment, Service, Secret (AI Core creds)
│   ├── validation/
│   ├── posting/
│   ├── postgres/               # StatefulSet/Deployment + PVC per database
│   ├── rabbitmq/
│   └── secrets.example.yaml
├── docker-compose.yml          # Full stack for local dev/testing
├── .env.example                # Sample environment configuration
└── README.md
```

---

## Prerequisites

- Docker 24+ and Docker Compose v2
- (For Kubernetes) `kubectl` and a cluster — [minikube](https://minikube.sigs.k8s.io/) or [kind](https://kind.sigs.k8s.io/) is sufficient; the NGINX Ingress controller enabled
- A Docker Hub (or equivalent) account to host the images
- Access to a deployed **SAP AI Core** model (optional — a mock mode is available for local runs and demos)

---

## Configuration

Copy `.env.example` to `.env` and fill in the values. Key variables:

```dotenv
# --- SAP AI Core ---
AICORE_AUTH_URL=https://<tenant>.authentication.<region>.hana.ondemand.com/oauth/token
AICORE_CLIENT_ID=<client-id>
AICORE_CLIENT_SECRET=<client-secret>
AICORE_BASE_URL=https://api.ai.<region>.aws.ml.hana.ondemand.com
AICORE_RESOURCE_GROUP=default
AICORE_DEPLOYMENT_ID=<deployment-id>
AICORE_MOCK=false            # set true to use canned extraction results (local dev / demo safety net)

# --- Databases (one per service) ---
POSTGRES_USER=documind
POSTGRES_PASSWORD=<change-me>

# --- RabbitMQ ---
RABBITMQ_DEFAULT_USER=documind
RABBITMQ_DEFAULT_PASS=<change-me>
RABBITMQ_QUEUE=doc.validated

# --- Resilience (ingestion → extraction) ---
CB_SLIDING_WINDOW=10
CB_FAILURE_RATE=50
CB_CALL_TIMEOUT_MS=2000
CB_WAIT_IN_OPEN_MS=10000
```

> Secrets (`AICORE_CLIENT_SECRET`, DB and RabbitMQ passwords) must never be committed. In Kubernetes they are provided via `Secret` objects — see `k8s/secrets.example.yaml`.

---

## Run locally with Docker Compose

Bring up the entire application — all four services, their databases, RabbitMQ and the gateway — with a single command:

```bash
cp .env.example .env     # then edit .env
docker compose up --build
```

Compose starts the containers in dependency order using health checks (databases and the broker become healthy before the services that depend on them). Once up:

```bash
# Upload a document
curl -F "file=@sample-invoice.pdf" http://localhost:8080/documents

# Check its status
curl http://localhost:8080/documents/{id}
```

Tear everything down:

```bash
docker compose down -v
```

---

## Deploy on Kubernetes

1. **Build and push images** with explicit version tags (never `latest`):

   ```bash
   docker build -t <DOCKERHUB_USERNAME>/ingestion-service:1.0.0 ./ingestion-service
   docker push <DOCKERHUB_USERNAME>/ingestion-service:1.0.0
   # repeat for extraction-service, validation-service, posting-service
   ```

   The same tags are referenced in the manifests under `k8s/`.

2. **Create secrets** (AI Core credentials, DB and RabbitMQ passwords):

   ```bash
   cp k8s/secrets.example.yaml k8s/secrets.yaml   # edit values
   kubectl apply -f k8s/secrets.yaml
   ```

3. **Apply the manifests:**

   ```bash
   kubectl apply -f k8s/
   ```

4. **Verify:**

   ```bash
   kubectl get pods
   kubectl get svc,ingress
   ```

The deployment includes a Deployment + Service per service, **2 replicas** for `ingestion-service` (the self-healing target), ConfigMaps for settings and Secrets for credentials, **liveness/readiness probes** backed by `/actuator/health`, **resource requests/limits** on every container, and **PersistentVolumeClaims** so database data survives pod restarts.

---

## API reference

| Service | Method | Endpoint | Description |
|---------|--------|----------|-------------|
| ingestion | `POST` | `/documents` | Upload a document and start the pipeline |
| ingestion | `GET` | `/documents/{id}` | Get the document's processing status |
| extraction | gRPC | `Extract(DocumentRequest)` | Extract fields via SAP AI Core |
| validation | `POST` | `/validate` | Apply business rules; emit `doc.validated` on success |
| posting | `GET` | `/postings/{id}` | Retrieve the final posted record |
| all | `GET` | `/actuator/health` | Liveness/readiness health check |

---

## Failure demonstrations

### (a) Circuit breaker

```bash
# 1. System healthy — upload flows to POSTED
curl -F "file=@sample-invoice.pdf" http://localhost:8080/documents

# 2. Stop the dependency
kubectl scale deploy/extraction-service --replicas=0

# 3. Send requests until the breaker opens → fallback returns EXTRACTION_PENDING
curl -F "file=@sample-invoice.pdf" http://localhost:8080/documents

# 4. Restore the service → breaker closes → pipeline recovers
kubectl scale deploy/extraction-service --replicas=1
```

Configured threshold `50%` over a window of `10` calls, call timeout `2s`, reset after `10s` in the open state.

### (b) Kubernetes self-healing

```bash
kubectl get pods -w
# in another terminal:
kubectl delete pod <ingestion-pod-name>
```

The Deployment's ReplicaSet continuously reconciles the actual replica count against the desired count, so it immediately schedules a replacement pod. Because `ingestion-service` runs 2 replicas behind a Service, requests keep succeeding on the surviving replica while the new pod starts.

---

## Why Docker — before & after

| Aspect | Without Docker | With Docker |
|--------|----------------|-------------|
| Setup | Install JDK 21, 4× PostgreSQL and RabbitMQ by hand on every machine | Environment baked into each image |
| Dependencies | Version conflicts between services | Each service isolated |
| Start order | Start each process manually in order | Compose handles it with health checks |
| Consistency | "Works on my machine" | Same image in Compose and Kubernetes |
| Deployment | Many manual steps | One command: `docker compose up --build` |

---

*Academic project — BITS Pilani WILP, Scalable Services Assignment 2.*
