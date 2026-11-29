#!/usr/bin/env bash
# ======================================================================
# deploy.sh — DocuMind AI one-shot cluster deploy
#
# Usage:
#   DOCKERHUB_USERNAME=your-hub-username ./deploy.sh
#
# What it does:
#   1. Validates that DOCKERHUB_USERNAME is set
#   2. Patches image tags in K8s manifests with the real Docker Hub user
#   3. Creates the documind namespace (idempotent)
#   4. Applies all manifests via kustomize in dependency order
#   5. Waits for all Deployments to become ready
#
# Prerequisites:
#   • kubectl configured and pointing at your cluster (minikube / kind)
#   • NGINX Ingress controller enabled:
#       minikube addons enable ingress
#       # or for kind: https://kind.sigs.k8s.io/docs/user/ingress/
#   • Images already pushed to Docker Hub (Step 1 of K8s deploy guide)
#   • k8s/secrets.yaml created from k8s/secrets.example.yaml
# ======================================================================
set -euo pipefail

DOCKERHUB_USERNAME="${DOCKERHUB_USERNAME:?Set DOCKERHUB_USERNAME before running this script}"
TAG="${IMAGE_TAG:-1.0.0}"
K8S_DIR="$(cd "$(dirname "$0")/k8s" && pwd)"

echo "==> Patching image references to ${DOCKERHUB_USERNAME}/<service>:${TAG}"
for svc in ingestion extraction validation posting; do
  sed -i.bak \
    "s|<DOCKERHUB_USERNAME>/${svc}-service:1.0.0|${DOCKERHUB_USERNAME}/${svc}-service:${TAG}|g" \
    "${K8S_DIR}/${svc}/deployment.yaml"
done

echo "==> Applying secrets (if k8s/secrets.yaml exists)"
if [ -f "${K8S_DIR}/secrets.yaml" ]; then
  kubectl apply -f "${K8S_DIR}/secrets.yaml"
else
  echo "    WARNING: ${K8S_DIR}/secrets.yaml not found — skipping."
  echo "    Copy k8s/secrets.example.yaml → k8s/secrets.yaml and fill values."
fi

echo "==> Applying all manifests via kustomize"
kubectl apply -k "${K8S_DIR}/"

echo "==> Waiting for infrastructure deployments"
kubectl rollout status deployment/ingestion-db  -n documind --timeout=120s
kubectl rollout status deployment/extraction-db -n documind --timeout=120s
kubectl rollout status deployment/validation-db -n documind --timeout=120s
kubectl rollout status deployment/posting-db    -n documind --timeout=120s
kubectl rollout status deployment/kafka         -n documind --timeout=120s

echo "==> Waiting for application deployments"
kubectl rollout status deployment/ingestion-service  -n documind --timeout=180s
kubectl rollout status deployment/extraction-service -n documind --timeout=180s
kubectl rollout status deployment/validation-service -n documind --timeout=180s
kubectl rollout status deployment/posting-service    -n documind --timeout=180s

echo ""
echo "==> All pods ready.  Current state:"
kubectl get pods -n documind
echo ""
echo "==> Services and Ingress:"
kubectl get svc,ingress -n documind
echo ""
echo "==> DocuMind AI is running.  Ingest a document:"
echo "    curl -F 'file=@sample-invoice.pdf' http://\$(minikube ip)/api/documents"
