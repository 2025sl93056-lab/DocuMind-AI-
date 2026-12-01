# Report contributions — Member 2 (Extraction & AI)

> Draft sections owned by M2 for the compiled 10–12 page report. M4 assembles
> these into the final document. Covers report **Section 1** (Domain &
> objectives) and **one Section 4 architecture decision** (plus a second), with
> a supporting AI-integration write-up.

---

## Section 1 — Domain and objectives

**Domain: Intelligent Document Processing (IDP) on SAP AI Core.**

Enterprises receive a continuous stream of unstructured business documents —
invoices, purchase orders, delivery notes, forms — that must be turned into
structured records in downstream systems. Done manually, this is slow,
expensive and error-prone; done as a single monolith, it scales poorly and is
fragile, because the slowest and least predictable step (an AI model call) sits
on the critical path and can stall everything behind it.

**DocuMind AI** is a microservices platform that automates this pipeline:

```
upload → extract (SAP AI Core) → validate (business rules) → post (final record)
```

The platform is split into four independently deployable services, each with a
single responsibility and its own database. This report's owning principle is
**resilience / fault isolation**: the AI-backed extraction step is wrapped so
that its latency or failure degrades gracefully instead of cascading.

**Objectives**

1. Convert an uploaded document into validated, structured fields with no manual
   data entry.
2. Keep the AI dependency isolated — a slow or unavailable model must never take
   down ingestion.
3. Remain vendor-independent: the extraction stage must run against SAP AI Core,
   any OpenAI-compatible endpoint, or a built-in mock, chosen by configuration
   alone.
4. Be reproducible and portable — identical images in Docker Compose and
   Kubernetes.

**Where extraction sits.** `extraction-service` is pipeline stage 2. It exposes
a gRPC `Extract(DocumentRequest) → ExtractionResult` endpoint called by
`ingestion-service`, runs the document through the configured AI provider,
persists the extracted fields (with per-field confidence and model version) to
its own PostgreSQL (`extraction_db`), and returns the structured result for the
rest of the pipeline to validate and post.

---

## Section 4 — Architecture decision A: gRPC on the internal hot path

**Decision.** The `ingestion → extraction` call uses **gRPC** (synchronous),
while external and simpler internal calls use REST and the downstream hand-off
uses an async queue.

**Context.** Extraction is the busiest internal interaction and is on the
critical path: ingestion cannot proceed until fields are returned. The payload
is a strongly-typed request (document id, filename, content-type, raw bytes) and
a strongly-typed result (repeated fields, confidence, model version, status).

**Alternatives considered.**
- *REST/JSON:* simplest and human-debuggable, but loosely typed and heavier on
  the wire for binary document content.
- *Message queue:* maximal decoupling, but wrong here — the caller needs the
  answer immediately to advance the pipeline and track status.

**Rationale.** gRPC gives a shared, versioned contract (`document.proto`
compiled on both sides), compact binary framing suited to document payloads, and
low-latency request/response with first-class deadlines — which we use as the
per-call timeout that feeds the circuit breaker. REST is retained where its
simplicity wins (the external upload API and `ingestion → validation`).

**Trade-offs.** gRPC adds a build-time code-generation step and is less
browser-friendly; we accept this because the call is internal and performance-
sensitive. The proto contract is the integration gate between M1 and M2.

---

## Section 4 — Architecture decision B: provider-agnostic AI with graceful degradation

**Decision.** Extraction talks to AI through a **single provider-agnostic
client** selected by configuration (`AI_PROVIDER` = `aicore` |
`openai-compatible` | mock), with a **timeout + bounded retry** on every call
and an `AI_MOCK` safety net — all switchable with **no code change**.

**Context.** SAP AI Core is the intended production model, but access and quota
are not guaranteed to be stable during development or a live demo, and the
project must not be hostage to one vendor's availability.

**Rationale.**
- **SAP AI Core (primary):** OAuth2 client-credentials token, then the deployed
  model's chat-inference endpoint with the `AI-Resource-Group` header.
- **OpenAI-compatible (fallback):** any `/chat/completions` endpoint — Groq free
  tier, OpenRouter, Together, or a local Ollama — same request/response shape.
- **Mock (default / safety net):** canned fields so the pipeline runs end-to-end
  with zero credentials and the live demo cannot be broken by a flaky network.
- **Timeout + retry:** the call fails fast and cleanly, surfacing as a gRPC
  error into ingestion's circuit breaker rather than hanging the pipeline.

This directly serves the core principle: the single most unreliable dependency
in the system is contained behind one swappable, time-bounded boundary.

**Trade-offs.** A common OpenAI-style chat contract is a lowest-common-
denominator; a provider's richer native features are not exploited. For field
extraction this is an acceptable and deliberate simplification.

---

## Supporting write-up — AI integration (feeds §3 and §7)

`extraction-service` keeps all AI behind the `AiExtractionClient` interface. A
config-driven factory (`AiConfig`) wires exactly one implementation at startup:

| `AI_PROVIDER` | Implementation | Credentials |
|---------------|----------------|-------------|
| `mock` (default) | `MockAiExtractionClient` | none |
| `aicore` | `SapAiCoreExtractionClient` (+ OAuth2 token provider) | `AICORE_*` |
| `openai-compatible` | `OpenAiCompatibleExtractionClient` | `AI_API_KEY`, `AI_BASE_URL`, `AI_MODEL` |

The two real providers share one chat-completion client
(`AbstractChatExtractionClient`): build a strict JSON-only prompt, POST within a
configured connect/read timeout, retry up to `AI_RETRY_MAX_ATTEMPTS`, and parse
the response into `{name, value, confidence}` fields plus an overall confidence.
Results are persisted to `extraction_db` with the model version for traceability.

**Failure behaviour.** If the AI call times out or errors after retries,
extraction returns a `FAILED` status; if `extraction-service` itself is
unreachable, ingestion's resilience4j breaker opens and the document is marked
`EXTRACTION_PENDING` for manual review. Either way the pipeline stays responsive.
