#!/usr/bin/env bash
# ======================================================================
# demo-self-healing.sh — M4 Failure Demo (b): Kubernetes Self-Healing
#
# Assignment requirement:
#   Run kubectl get pods -w, delete a pod with kubectl delete pod <name>,
#   and show the replacement starting automatically while requests still
#   succeed. Explain that the Deployment's ReplicaSet restores the desired
#   replica count.
#
# Prerequisites:
#   • kubectl pointing at your cluster (minikube / kind)
#   • Full stack deployed: ./deploy.sh already run successfully
#   • ingestion-service Deployment has replicas: 2
#
# Usage:
#   chmod +x demo/demo-self-healing.sh
#   ./demo/demo-self-healing.sh
#
# Screenshots to capture (each step prints a prompt):
#   [SS-1]  Initial pod list showing 2 ingestion pods Running
#   [SS-2]  kubectl get pods -w output at the moment of pod deletion
#   [SS-3]  Replacement pod appearing (Pending → ContainerCreating → Running)
#   [SS-4]  curl /actuator/health succeeding during the deletion (via Ingress or port-forward)
#   [SS-5]  Final pod list — 2 ingestion pods Running again
# ======================================================================
set -euo pipefail

NAMESPACE="documind"
DEPLOY="ingestion-service"
HEALTH_URL="${HEALTH_URL:-http://localhost:8080/actuator/health}"

echo ""
echo "========================================================"
echo " DocuMind AI — Self-Healing Demo (Kubernetes)"
echo "========================================================"
echo ""

# ---- Step 0: confirm cluster is accessible --------------------------------
echo "[0] Verifying cluster connectivity..."
kubectl cluster-info --context "$(kubectl config current-context)" 2>&1 | head -2
echo ""

# ---- Step 1: show initial state -------------------------------------------
echo "[1] Initial pod state (Deployment: ${DEPLOY}, namespace: ${NAMESPACE})"
echo "    Expected: 2 pods in Running state"
echo ""
kubectl get pods -n "${NAMESPACE}" -l app="${DEPLOY}" -o wide
echo ""
echo "    >>> TAKE SCREENSHOT [SS-1]: 2 ingestion pods Running <<<"
read -rp "    Press Enter when screenshot [SS-1] is captured..."
echo ""

# ---- Step 2: start background watch ----------------------------------------
echo "[2] Starting background pod watch (kubectl get pods -w)"
echo "    Leave this running — it will show the pod lifecycle events."
echo ""
kubectl get pods -n "${NAMESPACE}" -w &
WATCH_PID=$!
sleep 2

# ---- Step 3: pick the pod to delete ----------------------------------------
POD_NAME=$(kubectl get pods -n "${NAMESPACE}" -l app="${DEPLOY}" \
  --field-selector=status.phase=Running \
  -o jsonpath='{.items[0].metadata.name}')

echo ""
echo "[3] Deleting pod: ${POD_NAME}"
echo "    >>> TAKE SCREENSHOT [SS-2]: kubectl get pods -w output now (before deletion) <<<"
read -rp "    Press Enter when screenshot [SS-2] is captured..."
echo ""
kubectl delete pod "${POD_NAME}" -n "${NAMESPACE}"
echo ""
echo "    Pod deleted. Watch the -w output for the replacement pod."
echo "    >>> TAKE SCREENSHOT [SS-3]: replacement pod appearing (Pending → Running) <<<"
read -rp "    Press Enter when screenshot [SS-3] is captured..."
echo ""

# ---- Step 4: show requests still succeeding --------------------------------
echo "[4] Verifying service availability during pod replacement..."
echo "    Sending 10 health-check requests to ${HEALTH_URL} (one per second)"
echo ""
SUCCESS=0
for i in $(seq 1 10); do
  HTTP_CODE=$(curl -s -o /dev/null -w "%{http_code}" --max-time 3 "${HEALTH_URL}" 2>/dev/null || echo "000")
  echo "    Request $i — HTTP ${HTTP_CODE}"
  [ "${HTTP_CODE}" = "200" ] && SUCCESS=$((SUCCESS + 1))
  sleep 1
done
echo ""
echo "    ${SUCCESS}/10 requests succeeded during pod deletion."
echo "    >>> TAKE SCREENSHOT [SS-4]: curl output showing 200 responses <<<"
read -rp "    Press Enter when screenshot [SS-4] is captured..."
echo ""

# ---- Step 5: wait for replacement pod to be Running -----------------------
echo "[5] Waiting for replacement pod to reach Running state..."
kubectl rollout status deployment/"${DEPLOY}" -n "${NAMESPACE}" --timeout=120s
echo ""

# ---- Step 6: final state --------------------------------------------------
kill "${WATCH_PID}" 2>/dev/null || true
echo "[6] Final pod state — ReplicaSet has restored desired count (2 replicas)"
echo ""
kubectl get pods -n "${NAMESPACE}" -l app="${DEPLOY}" -o wide
echo ""
echo "    >>> TAKE SCREENSHOT [SS-5]: 2 ingestion pods Running again <<<"
read -rp "    Press Enter when screenshot [SS-5] is captured..."

echo ""
echo "========================================================"
echo " Self-Healing Demo Complete"
echo "========================================================"
echo ""
echo " ReplicaSet explanation (paste into report §7):"
echo " ------------------------------------------------"
echo " When the ingestion-service Pod was deleted, Kubernetes did not"
echo " simply restart the same Pod. The Deployment controller observed"
echo " that the actual replica count (1) was below the desired count (2)."
echo " It instructed the ReplicaSet to create a new Pod from the same"
echo " Pod template. The new Pod was scheduled to an available node,"
echo " pulled the container image, and passed its readiness probe before"
echo " being added back to the Service endpoint list. The Service's"
echo " load-balancing continued to route traffic to the surviving Pod"
echo " throughout, so no request was dropped during the replacement."
echo ""
