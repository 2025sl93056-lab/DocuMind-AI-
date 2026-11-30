#!/usr/bin/env bash
#
# DocuMind AI - happy-path demo (Member 2 drives this).
# Uploads a document to the ingestion gateway and polls until the pipeline
# reaches POSTED (or the EXTRACTION_PENDING fallback).
#
# Prereqs: full stack running locally, e.g.
#   docker compose up --build        (ingestion reachable on http://localhost:8080)
# or port-forward the ingestion service / ingress when running on Kubernetes.
#
# Usage:
#   ./happy-path-demo.sh [path-to-document]
#   GATEWAY=http://my-host:8080 ./happy-path-demo.sh

set -euo pipefail

GATEWAY="${GATEWAY:-http://localhost:8080}"
FILE="${1:-$(cd "$(dirname "$0")" && pwd)/sample-invoice.txt}"

echo "==> Gateway:  $GATEWAY"
echo "==> Document: $FILE"
echo

echo "==> Uploading (POST /documents) ..."
RESP="$(curl -s -S -F "file=@${FILE}" "${GATEWAY}/documents")"
echo "    $RESP"

ID="$(printf '%s' "$RESP" | sed -n 's/.*"documentId"[: ]*"\([^"]*\)".*/\1/p')"
if [ -z "$ID" ]; then
  echo "!! Could not parse documentId from response. Is the gateway up?" >&2
  exit 1
fi
echo "==> documentId: $ID"
echo

echo "==> Polling GET /documents/$ID ..."
for i in $(seq 1 25); do
  sleep 1
  STATUS_JSON="$(curl -s "${GATEWAY}/documents/${ID}")"
  echo "    [$i] $STATUS_JSON"
  case "$STATUS_JSON" in
    *'"status":"POSTED"'*)             echo; echo "==> SUCCESS: document reached POSTED"; exit 0 ;;
    *'EXTRACTION_PENDING'*)            echo; echo "==> FALLBACK: circuit breaker path (EXTRACTION_PENDING)"; exit 0 ;;
    *'"status":"FAILED"'*)             echo; echo "==> FAILED (see errorMessage)"; exit 1 ;;
  esac
done

echo; echo "!! Timed out waiting for a terminal status." >&2
exit 1
