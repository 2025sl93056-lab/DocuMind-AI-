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

echo ""
echo "========================================================"
echo " DocuMind AI — Happy Path Demo"
echo "========================================================"
echo ""

echo "[0] Service health check..."
for port in 8080 8081 8082 8083; do
  STATUS=$(curl -s -o /dev/null -w "%{http_code}" --max-time 3 "http://localhost:${port}/actuator/health" 2>/dev/null || echo "000")
  echo "    Port ${port}: HTTP ${STATUS}"
done
echo ""

echo "[1] Gateway:  $GATEWAY"
echo "    Document: $FILE"
echo ""

echo "[2] Uploading (POST /documents) ..."
RESP="$(curl -s -S -F "file=@${FILE}" "${GATEWAY}/documents")"
echo "    $RESP"

ID="$(printf '%s' "$RESP" | sed -n 's/.*"documentId"[: ]*"\([^"]*\)".*/\1/p')"
if [ -z "$ID" ]; then
  echo "!! Could not parse documentId from response. Is the gateway up?" >&2
  exit 1
fi
echo "    documentId: $ID"
echo ""

echo "[3] Polling GET /documents/$ID (up to 50s)..."
for i in $(seq 1 25); do
  sleep 2
  STATUS_JSON="$(curl -s "${GATEWAY}/documents/${ID}")"
  STATUS="$(printf '%s' "$STATUS_JSON" | sed -n 's/.*"status"[: ]*"\([^"]*\)".*/\1/p')"
  echo "    [$i] status: ${STATUS:-UNKNOWN}"
  case "$STATUS_JSON" in
    *'"status":"POSTED"'*)          echo; echo "==> SUCCESS: document reached POSTED"; break ;;
    *'EXTRACTION_PENDING'*)         echo; echo "==> FALLBACK: circuit breaker path (EXTRACTION_PENDING)"; break ;;
    *'"status":"FAILED"'*)          echo; echo "==> FAILED (see errorMessage)"; exit 1 ;;
  esac
  if [ "$i" -eq 25 ]; then
    echo; echo "!! Timed out waiting for a terminal status." >&2; exit 1
  fi
done

echo ""
echo "[4] Final document record:"
curl -s "${GATEWAY}/documents/${ID}"
echo ""
echo "========================================================"
echo " Happy path complete"
echo "========================================================"
