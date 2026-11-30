#!/usr/bin/env bash
# Run this once to push images to Docker Hub
# Usage: ./push-to-hub.sh
set -euo pipefail
DOCKERHUB_USERNAME="2025sl93039"
TAG="1.0.0"
echo "Logging in to Docker Hub as ${DOCKERHUB_USERNAME}..."
docker login -u "${DOCKERHUB_USERNAME}"
for svc in ingestion extraction validation posting; do
  echo "Pushing ${DOCKERHUB_USERNAME}/${svc}-service:${TAG}..."
  docker push "${DOCKERHUB_USERNAME}/${svc}-service:${TAG}"
done
echo ""
echo "All images pushed to Docker Hub."
echo "Verify at: https://hub.docker.com/u/${DOCKERHUB_USERNAME}"
