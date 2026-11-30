# DocuMind AI — Report Sections (M3 Contribution)
## §3 · Communication Table · §4 (M3 decision) · Kafka Producer/Consumer Demo

---

## Section 3 — Inter-Service Communication

### 3.1 Communication style table

Every interaction in the pipeline is listed below. The choice between synchronous
and asynchronous communication is justified on whether the caller needs an immediate
answer or whether the work can proceed independently.

| # | Caller | Callee | Protocol | Style | Justification |
|---|--------|--------|----------|-------|---------------|
| 1 | Client (browser / API consumer) | ingestion-service | REST / HTTP | Synchronous | Standard external API; caller needs an `{id, status}` response immediately to track the document |
| 2 | ingestion-service | extraction-service | gRPC | Synchronous | Caller must have extracted fields before it can advance the pipeline; typed binary contract and per-call deadline feed the circuit breaker |
| 3 | ingestion-service | validation-service | REST / HTTP | Synchronous | Caller needs a pass/fail result immediately to decide the document's next status (`VALIDATED` vs `REJECTED`) |
| 4 | validation-service | posting-service | Apache Kafka | Asynchronous | Posting can happen in the background; decoupling means posting downtime has zero impact on ingestion or validation; at-least-once delivery ensures no message is lost |

### 3.2 Synchronous interactions (REST and gRPC)

**REST (interactions 1 and 3):** used at the external boundary and for simple
internal calls where JSON payloads are small and human-debuggability matters.
Both calls are made within a configured timeout; validation failures (HTTP 4xx)
are propagated back to the client as structured error responses.

**gRPC (interaction 2):** used on the internal hot path between ingestion and
extraction. The proto contract (`document.proto`) is compiled on both sides,
giving compile-time type safety. The binary Protobuf encoding is efficient for
document payloads, and the gRPC channel deadline provides the per-call timeout
that feeds resilience4j's circuit breaker. Switching this call to REST would
require additional type negotiation and lose the compile-time contract guarantee.

### 3.3 Asynchronous interaction — Kafka (interaction 4)

**Topic:** `doc.validated` (3 partitions, replication-factor 1 for single-broker demo)
**Dead-letter topic:** `doc.validated-dlt` (1 partition)
**Consumer group:** `posting-service-group`

Validation publishes a `DocumentValidatedEvent` after every successful validation.
Posting consumes that event, writes the final record, and manually commits the
offset only after a successful write. If posting fails after three retry attempts
(`FixedBackOff(1000, 3)`), the message is routed to the DLT via
`DeadLetterPublishingRecoverer`, preventing a poison-pill record from blocking
the partition.

**Why async is correct here:**
- Posting writes to an external system; its latency should not affect the
  client's upload response time.
- If posting is temporarily unavailable the message persists in the topic;
  posting recovers and processes it without any upstream intervention.
- The DLT provides an audit trail for messages that could not be posted after
  retries, without losing data.

### 3.4 Failure behaviour per interaction

| Interaction | Failure scenario | Behaviour |
|-------------|-----------------|-----------|
| Client → ingestion | ingestion down | Client receives connection refused / 503 |
| ingestion → extraction | extraction slow/down | Timeout (2 s) → circuit breaker counts failure → after 5/10 failures breaker opens → `EXTRACTION_PENDING` fallback returned to client; no thread held |
| ingestion → validation | validation down | HTTP timeout → document marked `VALIDATION_FAILED`; client notified |
| validation → posting | posting down | Kafka message persists in topic; posting consumes on recovery; DLT handles repeated poison-pill failures |

---

## Section 4 — Architecture Decision (M3): Asynchronous Queue for the Validation → Posting Stage

**Decision.** Use Apache Kafka (KRaft mode, no ZooKeeper) for the
`validation → posting` hand-off rather than a synchronous REST or gRPC call.

**Context.** Posting is the last step of the pipeline. Unlike extraction, whose
result determines what fields we have, posting's only job is to record the final
outcome in the posting store. The caller (validation) does not need a result
from posting to complete its own work; it only needs to know that the event was
durably accepted.

**Alternatives considered.**

| Option | Why rejected |
|--------|--------------|
| Synchronous REST from validation to posting | Posting latency or downtime would block validation, raising the blast radius of a posting failure |
| Direct database insert from validation into posting's DB | Breaks the database-per-service pattern; creates a hidden coupling |
| In-process event (same JVM) | Impossible — services are separately deployed containers |

**Rationale.** Kafka provides durable, ordered, at-least-once delivery with a
consumer group that can be scaled independently. If posting is restarted, it
replays from its last committed offset — no message is lost and no orchestration
is needed. The DLT isolates poison-pill records so a single bad message cannot
freeze the consumer. KRaft mode removes the ZooKeeper dependency, simplifying
the Compose and Kubernetes topology.

**Trade-offs.** The pipeline is now eventually consistent between validation and
posting: a client polling for `POSTED` status will see `VALIDATED` briefly after
the validation step. This is acceptable; the client-facing status transitions
(`RECEIVED → EXTRACTED → VALIDATED → POSTED`) are observable via
`GET /documents/{id}` on ingestion-service.

---

## Section 7 — Kafka Producer / Consumer Demo (M3 contribution)

### Setup

```bash
# Option A — Docker Compose (local)
cp .env.example .env
docker compose up -d kafka kafka-init validation-db posting-db
docker compose up -d validation-service posting-service
docker compose logs -f validation-service posting-service

# Option B — Kubernetes cluster
kubectl get pods -n documind | grep -E 'kafka|validation|posting'
```

### Step 1 — Verify topics exist

```bash
# Docker Compose
docker compose exec kafka \
  /opt/kafka/bin/kafka-topics.sh \
    --bootstrap-server localhost:9092 --list
# Expected output includes: doc.validated   doc.validated-dlt

# Kubernetes
kubectl exec -n documind deploy/kafka -- \
  /opt/kafka/bin/kafka-topics.sh \
    --bootstrap-server localhost:9092 --list
```

**[Screenshot 1 — topic list showing doc.validated and doc.validated-dlt]**

### Step 2 — Trigger a validation event (happy path)

```bash
# 1. Upload a document via ingestion
RESP=$(curl -s -X POST http://localhost:8080/api/documents \
  -F "file=@demo/sample-invoice.txt" \
  -F "filename=sample-invoice.txt")
DOC_ID=$(echo $RESP | python3 -c "import json,sys; print(json.load(sys.stdin)['id'])")
echo "Document ID: $DOC_ID"

# 2. Poll status until VALIDATED or POSTED
for i in $(seq 1 15); do
  STATUS=$(curl -s http://localhost:8080/api/documents/$DOC_ID | python3 -c "import json,sys; print(json.load(sys.stdin)['status'])")
  echo "[$i] Status: $STATUS"
  [ "$STATUS" = "POSTED" ] && break
  sleep 2
done
```

**[Screenshot 2 — status progressing RECEIVED → EXTRACTED → VALIDATED → POSTED]**

### Step 3 — Observe the Kafka consumer lag (confirms message was consumed)

```bash
# Docker Compose
docker compose exec kafka \
  /opt/kafka/bin/kafka-consumer-groups.sh \
    --bootstrap-server localhost:9092 \
    --group posting-service-group --describe
# Expected: LAG = 0 for all partitions after posting consumes the message

# Kubernetes
kubectl exec -n documind deploy/kafka -- \
  /opt/kafka/bin/kafka-consumer-groups.sh \
    --bootstrap-server localhost:9092 \
    --group posting-service-group --describe
```

**[Screenshot 3 — consumer group describe showing LAG = 0]**

### Step 4 — Demonstrate message persistence (posting down)

```bash
# Stop posting-service to simulate downtime
docker compose stop posting-service   # or: kubectl scale deploy/posting-service --replicas=0 -n documind

# Upload another document — it will reach VALIDATED but not POSTED
RESP2=$(curl -s -X POST http://localhost:8080/api/documents \
  -F "file=@demo/sample-invoice.txt" -F "filename=sample-invoice-2.txt")
DOC_ID2=$(echo $RESP2 | python3 -c "import json,sys; print(json.load(sys.stdin)['id'])")
sleep 8
curl -s http://localhost:8080/api/documents/$DOC_ID2 | python3 -c "import json,sys; print(json.load(sys.stdin)['status'])"
# Expected: VALIDATED (message waiting in topic)

# Check lag has grown
docker compose exec kafka \
  /opt/kafka/bin/kafka-consumer-groups.sh \
    --bootstrap-server localhost:9092 \
    --group posting-service-group --describe
# Expected: LAG = 1
```

**[Screenshot 4 — status VALIDATED, consumer group LAG = 1]**

### Step 5 — Restart posting-service and confirm recovery

```bash
docker compose start posting-service   # or: kubectl scale deploy/posting-service --replicas=1 -n documind
sleep 15

# Status should now be POSTED
curl -s http://localhost:8080/api/documents/$DOC_ID2 | python3 -c "import json,sys; print(json.load(sys.stdin)['status'])"
# Expected: POSTED

# LAG back to 0
docker compose exec kafka \
  /opt/kafka/bin/kafka-consumer-groups.sh \
    --bootstrap-server localhost:9092 \
    --group posting-service-group --describe
```

**[Screenshot 5 — status POSTED after recovery, LAG = 0]**
