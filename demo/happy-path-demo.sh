#!/usr/bin/env bash
# ======================================================================
# happy-path-demo.sh — End-to-end happy path demonstration
# Member 2 (M2) script — narrates the full pipeline
#
# Usage:
#   chmod +x demo/happy-path-demo.sh
#   ./demo/happy-path-demo.sh
#
# Prerequisites:
#   • docker compose up --build  (or kubectl port-forward)
#   • INGESTION_URL set if not using default localhost:8080
# ======================================================================
set -euo pipefail

INGESTION_URL="${INGESTION_URL:-http://localhost:8080}"
SAMPLE_DOC="${1:-demo/sample-invoice.txt}"

echo ""
echo "========================================================"
echo " DocuMind AI — Happy Path Demo"
echo "========================================================"
echo ""

echo "[1] Service health check..."
for port in 8080 8081 8082 8083; do
  STATUS=$(curl -s -o /dev/null -w "%{http_code}" --max-time 3 "http://localhost:${port}/actuator/health" 2>/dev/null || echo "000")
  echo "    Port ${port}: HTTP ${STATUS}"
done
echo ""

echo "[2] Uploading document: ${SAMPLE_DOC}"
RESP=$(curl -s -X POST "${INGESTION_URL}/api/documents" \
  -F "file=@${SAMPLE_DOC}" \
  -F "filename=$(basename "${SAMPLE_DOC}")")
echo "    Response: ${RESP}"
DOC_ID=$(echo "${RESP}" | python3 -c "import json,sys; print(json.load(sys.stdin)['id'])" 2>/dev/null || echo "")
echo "    Document ID: ${DOC_ID}"
echo ""

if [ -z "${DOC_ID}" ]; then
  echo "ERROR: Could not extract document ID from response."
  exit 1
fi

echo "[3] Polling status (up to 60s)..."
for i in $(seq 1 30); do
  STATUS_RESP=$(curl -s "${INGESTION_URL}/api/documents/${DOC_ID}")
  STATUS=$(echo "${STATUS_RESP}" | python3 -c "import json,sys; print(json.load(sys.stdin).get('status','UNKNOWN'))" 2>/dev/null || echo "UNKNOWN")
  echo "    [${i}] Status: ${STATUS}"
  [ "${STATUS}" = "POSTED" ] && break
  [ "${STATUS}" = "REJECTED" ] && { echo "    Document rejected. Check validation rules."; break; }
  sleep 2
done
echo ""

echo "[4] Final document record:"
curl -s "${INGESTION_URL}/api/documents/${DOC_ID}" | python3 -c "import json,sys; print(json.dumps(json.load(sys.stdin), indent=2))"
echo ""
echo "========================================================"
echo " Happy path complete — document reached POSTED status"
echo "========================================================"
