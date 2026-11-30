# DocuMind AI — Report Sections (M1 Contribution)
## §2 · Core Principle · §4 (M1 decision) · §7 (M1 demo)

---

## §2 — Core Principle: Resilience and Fault Isolation

### 2.1 Motivation

DocuMind AI relies on an external AI inference endpoint (SAP AI Core) to extract fields
from uploaded documents. AI inference calls are inherently latency-prone: network
round-trips, model load times, and provider throttling can all introduce multi-second
delays or hard failures. Without a protective mechanism, a single slow or unavailable
inference endpoint would stall every upload request, exhaust HTTP thread pools, and
cascade into a full application outage.

The core design principle adopted for DocuMind AI is therefore **resilience and fault
isolation**: the system must continue to function — in a degraded but predictable mode —
when any individual downstream service is unavailable, and must recover automatically
once that service is restored.

### 2.2 Where the Principle Is Applied

The principle is applied at three distinct layers of the pipeline:

| Layer | Mechanism | Location |
|-------|-----------|----------|
| `ingestion → extraction` (synchronous gRPC) | **Circuit breaker + call timeout** (resilience4j) | `ExtractionGrpcClient` |
| `extraction → SAP AI Core` (HTTP inference) | **Timeout + exponential retry** | `Retrier`, `AiProperties` |
| `validation → posting` (async event) | **Kafka at-least-once delivery + Dead Letter Topic** | `KafkaConsumerConfig` |

### 2.3 Circuit Breaker on the Hot Path

The most critical resilience component is the circuit breaker protecting the
`ingestion-service → extraction-service` gRPC call. This call sits on the synchronous
request path: the client's `POST /documents` request blocks until the pipeline completes
or the breaker opens.

The circuit breaker (resilience4j `COUNT_BASED` mode) is configured as follows:

| Parameter | Value | Rationale |
|-----------|-------|-----------|
| Sliding window size | 10 calls | Small enough to react quickly; large enough to avoid noise from one slow request |
| Failure-rate threshold | 50% | Opens after 5 failures in the last 10 calls |
| Call timeout | 2 s | AI Core P99 latency target; prevents a single slow call from holding threads |
| Wait in open state | 10 s | Gives extraction-service time to restart or recover |
| Half-open trial calls | 3 | Probes recovery cautiously before fully closing |
| Fallback | Mark document `EXTRACTION_PENDING` | Pipeline can be retried; no data is lost |

When the breaker is **open**, `POST /documents` still returns `202 Accepted` immediately,
with the document status set to `EXTRACTION_PENDING`. No thread is held, no error is
propagated to the client, and the document can be reprocessed once the breaker closes.

### 2.4 Fault Isolation in the Async Stage

The asynchronous Kafka queue between `validation-service` and `posting-service` provides
a second layer of fault isolation. Because `posting-service` is a Kafka consumer rather
than a synchronous call target, its unavailability has zero impact on upstream services.
The `doc.validated` message persists in the Kafka topic until `posting-service` recovers
and consumes it. A Dead Letter Topic (`doc.validated-dlt`) handles poison-pill messages
that fail after three retry attempts, preventing a single bad record from blocking the
consumer.

### 2.5 Summary

The combination of a circuit breaker on the AI-backed synchronous path and a durable
asynchronous queue on the posting path ensures that no single point of failure can
collapse the pipeline. The system degrades gracefully: documents that cannot be extracted
are marked `EXTRACTION_PENDING`; documents that cannot be posted remain in the Kafka
topic. Both states are recoverable without manual intervention once the failed service
returns.

---

## §4 (M1 Architecture Decision) — Circuit Breaker on the AI-Backed Extraction Path

### Decision

Wrap the `ingestion-service → extraction-service` gRPC call with a **resilience4j
circuit breaker** using a `COUNT_BASED` sliding window, and enforce a **2-second per-call
deadline** via the gRPC channel.

### Context

The extraction stage delegates to SAP AI Core (or an OpenAI-compatible endpoint) over
HTTP. These inference calls have variable and sometimes high latency. The ingestion
service calls extraction synchronously on the request path, so any latency or failure in
extraction directly affects every document upload.

Three alternatives were considered:

| Option | Description | Why rejected / chosen |
|--------|-------------|----------------------|
| No protection | Let failures propagate to the client | Cascading failures; thread exhaustion under load |
| Simple timeout only | Cancel the call after 2 s, return an error | Client receives a hard error rather than a recoverable state; no open-circuit logic |
| Retry only | Retry up to N times before failing | Amplifies load on an already-failing service ("thundering herd"); no fast-fail when the service is clearly down |
| **Circuit breaker + timeout** ✓ | Open after 50% failures; 2 s deadline; fallback to `EXTRACTION_PENDING` | Fail-fast during outages; self-healing (closes after 10 s + 3 trial calls); client always gets a response |

### Consequences

**Positive:**
- The pipeline never blocks indefinitely on a failed AI endpoint.
- The fallback status (`EXTRACTION_PENDING`) is explicit and retryable.
- The breaker exposes its state via `/actuator/health` — observable in both Compose and Kubernetes.
- Recovery is automatic: once the threshold of successful half-open calls is met, the breaker closes with no manual intervention.

**Negative / trade-offs:**
- A `COUNT_BASED` window of 10 means the breaker cannot open until at least 10 calls have been recorded. For very low traffic this delays detection.
- Documents in `EXTRACTION_PENDING` require a re-submit mechanism (not yet implemented in this version) to fully automate recovery.

---

## §7 (M1 Demo) — Failure Demonstration (a): Circuit Breaker Sequence

### Overview

This demonstration shows the full circuit-breaker lifecycle:
**healthy → extraction failure → breaker opens → fallback activated → extraction
restored → breaker closes → pipeline resumes**.

### Pre-conditions

- Full stack running: `docker compose up --build` (or on Kubernetes)
- `AI_PROVIDER=mock` and `AI_MOCK=true` in `.env` (guaranteed successful extraction baseline)
- `jq` installed for readable JSON output

### Step 1 — Verify healthy baseline

```bash
# Upload a document and confirm it reaches POSTED
curl -s -F "file=@sample.pdf" http://localhost:8080/documents | jq .
# → { "documentId": "<uuid>", "status": "RECEIVED", ... }

curl -s http://localhost:8080/documents/<uuid> | jq .status
# → "POSTED"  (after a few seconds)

# Confirm circuit breaker is CLOSED
curl -s http://localhost:8080/actuator/health | jq '.components.circuitBreakers'
# → extractionService: { "state": "CLOSED", ... }
```

![Screenshot 1 — healthy pipeline, breaker CLOSED](screenshots/S1%2030-11-2026%20at%2016.15.43.png)

---

### Step 2 — Simulate extraction failure

```bash
# Docker Compose: stop the extraction-service container
docker compose stop extraction-service

# Kubernetes alternative:
# kubectl scale deploy/extraction-service --replicas=0 -n documind
```

![Screenshot 2 — extraction-service container stopped](screenshots/s2.png)

---

### Step 3 — Drive failures to open the breaker

```bash
# Send 12 uploads — first 10 count toward the sliding window,
# breaker opens once failure rate exceeds 50%
for i in $(seq 1 12); do
  RESP=$(curl -s -F "file=@sample.pdf" http://localhost:8080/documents)
  ID=$(echo $RESP | jq -r .documentId)
  sleep 1
  STATUS=$(curl -s http://localhost:8080/documents/$ID | jq -r .status)
  echo "Upload $i → $STATUS"
done
```

Expected output — after the threshold:
```
Upload 1  → EXTRACTION_PENDING
Upload 2  → EXTRACTION_PENDING
...
Upload 6  → EXTRACTION_PENDING   ← breaker opens here (≥50% failure rate)
Upload 7  → EXTRACTION_PENDING   ← breaker is OPEN; fallback fires immediately (no gRPC attempt)
...
```

```bash
# Confirm breaker is now OPEN
curl -s http://localhost:8080/actuator/health | jq '.components.circuitBreakers'
# → extractionService: { "state": "OPEN", ... }
```

![Screenshot 3 — loop output showing EXTRACTION_PENDING, breaker state OPEN](screenshots/s3.png)

---

### Step 4 — Wait for open-state timeout, then restore extraction

```bash
# Breaker stays OPEN for 10 seconds (waitDurationInOpenState)
# Restore extraction-service
docker compose start extraction-service

# Kubernetes: kubectl scale deploy/extraction-service --replicas=1 -n documind
```

![Screenshot 4 — extraction-service restarted](screenshots/s4.png)

---

### Step 5 — Observe half-open → closed recovery

After 10 seconds the breaker transitions to **HALF_OPEN** and allows 3 trial calls.

```bash
# Send 3 uploads during the half-open window
for i in 1 2 3; do
  RESP=$(curl -s -F "file=@sample.pdf" http://localhost:8080/documents)
  ID=$(echo $RESP | jq -r .documentId)
  sleep 2
  curl -s http://localhost:8080/documents/$ID | jq '{status,errorMessage}'
done

# If all 3 succeed the breaker closes
curl -s http://localhost:8080/actuator/health | jq '.components.circuitBreakers'
# → extractionService: { "state": "CLOSED", "failureRate": "0.0%" }
```

![Screenshot 5 — 3 successful trial calls, breaker state transitions HALF_OPEN → CLOSED](screenshots/s5.png)

---

### Step 6 — Confirm full recovery

```bash
RESP=$(curl -s -F "file=@sample.pdf" http://localhost:8080/documents)
ID=$(echo $RESP | jq -r .documentId)
sleep 3
curl -s http://localhost:8080/documents/$ID | jq .status
# → "POSTED"
```

![Screenshot 6 — status POSTED, full pipeline resumed](screenshots/s6.png)

---

### Circuit breaker configuration summary (for report)

| Parameter | Value | Configured in |
|-----------|-------|---------------|
| Sliding window type | COUNT_BASED | `application.yml` |
| Sliding window size | 10 | `application.yml` |
| Failure-rate threshold | 50% | `application.yml` |
| Call timeout | 2 s | `ExtractionGrpcClient` (gRPC deadline) |
| Wait in open state | 10 s | `application.yml` |
| Half-open trial calls | 3 | `application.yml` |
| Fallback | `EXTRACTION_PENDING` | `ExtractionGrpcClient.extractionFallback()` |
