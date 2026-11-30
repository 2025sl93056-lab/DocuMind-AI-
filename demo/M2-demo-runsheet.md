# M2 live-demo run sheet — happy path (≈3 min of the team's 10)

Member 2 owns the end-to-end happy path: a document entering the gateway and
coming out as a posted record, narrating each hop.

## Before the session
- [ ] `docker compose up --build` → wait until all services are healthy
      (`docker compose ps` shows healthy), **or** deploy to the cluster and
      port-forward ingestion.
- [ ] Confirm the AI mode for the demo (see below). Default is **mock** — safe.
- [ ] Have `demo/sample-invoice.txt` ready; dry-run `demo/happy-path-demo.sh` once.

## AI mode options (pick one, set in `.env`, no code change)
| Mode | `.env` | Needs |
|------|--------|-------|
| Mock (safe default) | `AI_MOCK=true` | nothing |
| Groq free LLM | `AI_MOCK=false` `AI_PROVIDER=openai-compatible` `AI_BASE_URL=https://api.groq.com/openai/v1` `AI_MODEL=llama-3.1-8b-instant` `AI_API_KEY=...` | free Groq key |
| SAP AI Core | `AI_MOCK=false` `AI_PROVIDER=aicore` + `AICORE_*` | AI Core deployment |

> Recommended: run the happy path on a **real provider** (Groq or AI Core) to
> show genuine extraction, keeping `AI_MOCK=true` as the one-line fallback if the
> network misbehaves on the day.

## Live script (what I say + do)
1. **Show it healthy** — `docker compose ps` (or `kubectl get pods`). All green.
2. **Upload** — run `./demo/happy-path-demo.sh`. “I POST a document to the
   ingestion gateway; it returns 202 with a document id and starts the pipeline.”
3. **Narrate the hops while polling** — “ingestion calls **extraction over
   gRPC**; extraction runs the document through the **AI provider** and persists
   the fields; ingestion then calls **validation over REST**; validation
   publishes `doc.validated` to **Kafka**; posting consumes it and writes the
   final record.”
4. **Show the result** — the status reaches `POSTED`. Optionally show the
   extracted fields in `extraction_db` or the posted record from posting-service.
5. **Hand off to M1** — “now we show what happens when the AI stage fails” →
   circuit-breaker demo.

## One-liners to keep handy
```bash
docker compose ps
./demo/happy-path-demo.sh
# peek at what extraction stored (mock or real):
docker compose exec extraction-db psql -U documind -d extraction_db -c \
  'select document_id,status,confidence,model_version from extraction_record order by id desc limit 5;'
```
