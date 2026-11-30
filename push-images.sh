#!/usr/bin/env bash
# ======================================================================
# push-images.sh — Build and push all 4 DocuMind AI images to Docker Hub
#
# Usage:
#   DOCKERHUB_USERNAME=2025sl93039 ./push-images.sh
#
# What it does:
#   1. Builds each service image using its own Dockerfile (multi-stage)
#   2. Tags as <DOCKERHUB_USERNAME>/<service>:1.0.0
#   3. Pushes to Docker Hub
#   4. Patches all 4 k8s deployment.yaml files with the real image reference
#   5. Commits and pushes the patched manifests to git
#
# Prerequisites:
#   • Docker Desktop running
#   • docker login completed (docker login -u <DOCKERHUB_USERNAME>)
#   • Run from the repo root: ./push-images.sh
# ======================================================================
set -euo pipefail

DOCKERHUB_USERNAME="${DOCKERHUB_USERNAME:?Set DOCKERHUB_USERNAME before running this script}"
TAG="${IMAGE_TAG:-1.0.0}"
REPO_ROOT="$(cd "$(dirname "$0")" && pwd)"

echo "==> Docker Hub username : ${DOCKERHUB_USERNAME}"
echo "==> Image tag           : ${TAG}"
echo "==> Repo root           : ${REPO_ROOT}"
echo ""

# ---- Build + push each service -------------------------------------------
for svc in ingestion extraction validation posting; do
  IMAGE="${DOCKERHUB_USERNAME}/${svc}-service:${TAG}"
  CONTEXT="${REPO_ROOT}/${svc}-service"

  echo "------------------------------------------------------------"
  echo "  Building  : ${IMAGE}"
  echo "  Context   : ${CONTEXT}"
  echo "------------------------------------------------------------"
  docker build -t "${IMAGE}" "${CONTEXT}"

  echo "  Pushing   : ${IMAGE}"
  docker push "${IMAGE}"
  echo ""
done

# ---- Patch k8s deployment manifests with real image references -----------
echo "==> Patching k8s deployment manifests with real image tags..."
for svc in ingestion extraction validation posting; do
  MANIFEST="${REPO_ROOT}/k8s/${svc}/deployment.yaml"
  sed -i.bak \
    "s|<DOCKERHUB_USERNAME>/${svc}-service:1.0.0|${DOCKERHUB_USERNAME}/${svc}-service:${TAG}|g" \
    "${MANIFEST}"
  rm -f "${MANIFEST}.bak"
  echo "  Patched: ${MANIFEST}"
done
echo ""

# ---- Commit and push the patched manifests --------------------------------
echo "==> Committing patched deployment manifests..."
cd "${REPO_ROOT}"
git config user.email "2025sl93039@wilp.bits-pilani.ac.in" 2>/dev/null || true
git config user.name "Aryan Kumar Singh (M4)" 2>/dev/null || true
git add k8s/ingestion/deployment.yaml \
        k8s/extraction/deployment.yaml \
        k8s/validation/deployment.yaml \
        k8s/posting/deployment.yaml
git commit -m "feat(M4): update k8s deployment images to ${DOCKERHUB_USERNAME}/*:${TAG}

Replace <DOCKERHUB_USERNAME> placeholder with real Docker Hub username.
Images pushed to Docker Hub with explicit version tag ${TAG}.
Registry: https://hub.docker.com/u/${DOCKERHUB_USERNAME}"

git push origin main
echo ""

echo "==> All images pushed and manifests updated."
echo ""
echo "    Next step: deploy to cluster"
echo "    DOCKERHUB_USERNAME=${DOCKERHUB_USERNAME} ./deploy.sh"
