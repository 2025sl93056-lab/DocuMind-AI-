# DocuMind AI — Report Sections (M4 Contribution)
## §5 · Docker  |  §6 · Kubernetes  |  §8 · Conclusion

---

## Section 5 — Docker: Containerisation and Repeatable Deployment

### 5.1 Before Docker — complexity without containers

Without Docker, deploying DocuMind AI on a fresh machine requires the following manual
sequence for **every developer and every environment**:

| Step | Without Docker | Effort |
|------|---------------|--------|
| Java 21 JDK | Install Temurin 21; set `JAVA_HOME`; verify with `java -version` | ~10 min |
| Maven 3.9 | Download, unpack, add to `PATH` | ~5 min |
| PostgreSQL × 4 | Install, create four databases, users, and schemas | ~20 min |
| Apache Kafka (KRaft) | Download, configure `server.properties` for KRaft, format storage, start broker | ~15 min |
| Proto code generation | Install `protoc`; configure the Maven plugin; re-run on every `.proto` change | ~10 min |
| Build all 4 services | `mvn package` per service, resolve order manually | ~8 min |
| Start all processes | 9 processes (4 services + 4 DBs + Kafka); manage PIDs, logs, and port conflicts manually | Ongoing |
| **Total cold-start time** | **~70 minutes; non-reproducible across OS versions** | |

**After Docker:**

```bash
cp .env.example .env
docker compose up --build
```

One command. Cold-start time on a machine with Docker Desktop installed: **~8–12 minutes**
(image pull + Maven build inside containers). Subsequent starts with cached layers: **< 2 minutes**.
The environment is identical on every developer's laptop, the CI runner, and the demo machine.

### 5.2 Dockerfile strategy — multi-stage build

Every service uses a **two-stage Dockerfile** based on the team template (`Dockerfile.template`).

```
Stage 1 (build): maven:3.9-eclipse-temurin-21
  ├── Copies pom.xml first  → dependency layer cached until pom.xml changes
  ├── RUN mvn dependency:go-offline
  ├── Copies src/
  └── RUN mvn package -DskipTests  → produces target/*.jar

Stage 2 (runtime): eclipse-temurin:21-jre-alpine
  ├── addgroup/adduser app  → non-root principle of least privilege
  ├── COPY --from=build target/*.jar app.jar
  └── ENTRYPOINT ["java", "-jar", "/app/app.jar"]
```

**Base image justification:**

| Stage | Image | Reason |
|-------|-------|--------|
| Build | `maven:3.9-eclipse-temurin-21` | Full JDK 21 required to run `protoc` via `protobuf-maven-plugin`; Temurin is the free, LTS community JDK — identical bytecode to Oracle JDK |
| Runtime | `eclipse-temurin:21-jre-alpine` | JRE only (no compiler, no Maven, no `protoc`) — smallest possible attack surface; Alpine base reduces image size by ~200 MB vs. a Debian equivalent |

**Result:** final image size ~180 MB vs. ~600 MB for a build-tools-included image. No
source code, no Maven repository, and no build secrets are present in the runtime layer.

### 5.3 Per-service Dockerfile summary

| Service | EXPOSE ports | Notable config |
|---------|-------------|----------------|
| ingestion-service | 8080 | Standard HTTP only |
| extraction-service | 8081 (HTTP), 9090 (gRPC) | Two ports: REST health + gRPC inference |
| validation-service | 8082 | Kafka producer; server port overridden via env |
| posting-service | 8083 | Kafka consumer; server port overridden via env |

### 5.4 Docker Compose — full local stack

`docker compose up --build` starts the **complete application** including:
- 4 Spring Boot services
- 4 PostgreSQL 16-alpine databases (one per service)
- Apache Kafka 3.8 in KRaft mode (no ZooKeeper)
- `kafka-init` one-shot container that creates `doc.validated` and `doc.validated-dlt` topics

**Key Compose features implemented:**

| Feature | Implementation |
|---------|---------------|
| Health-based start order | `depends_on: condition: service_healthy` on every application service; DBs and Kafka checked before services start |
| Shared network | `documind-net` bridge network; services reach each other by container name (DNS) |
| Named volumes | `ingestion-db-data`, `extraction-db-data`, `validation-db-data`, `posting-db-data`, `kafka-data` — data persists across `docker compose down` and restart |
| `.env.example` | All variables externalised; no credentials in the Compose file; `cp .env.example .env` is the only setup step |
| Non-root containers | Build stage creates `app` user in each Dockerfile; runtime process does not run as root |

```bash
# Full local stack start
cp .env.example .env
docker compose up --build

# Verify all containers healthy
docker compose ps

# Run a quick smoke test
curl http://localhost:8080/actuator/health
curl http://localhost:8081/actuator/health
curl http://localhost:8082/actuator/health
curl http://localhost:8083/actuator/health
```

### 5.5 Registry — Docker Hub image push

All four images are built and pushed to Docker Hub with explicit **semantic version tags**
(`1.0.0`). The `latest` tag is never used; manifests reference the exact version tag so
rollbacks are deterministic.

```bash
# Build and push all images (run after docker compose up --build confirms images build)
DOCKERHUB_USERNAME=2025sl93039

for svc in ingestion extraction validation posting; do
  docker build -t ${DOCKERHUB_USERNAME}/${svc}-service:1.0.0 ./${svc}-service/
  docker push ${DOCKERHUB_USERNAME}/${svc}-service:1.0.0
done

# Verify on Docker Hub
docker pull ${DOCKERHUB_USERNAME}/ingestion-service:1.0.0
```

The same tag (`1.0.0`) is used in all Kubernetes Deployment manifests, ensuring
the cluster always runs the exact image that was validated in Compose.

### 5.6 Before-and-after comparison summary

| Dimension | Without Docker | With Docker |
|-----------|---------------|-------------|
| Cold-start time | ~70 min | ~10 min |
| Reproducibility | "Works on my machine" | Identical on all machines |
| Process management | Manual PIDs; port conflicts common | `docker compose up/down` |
| Dependency isolation | Shared system JDK/Postgres versions | Each service has its own isolated layer |
| CI/CD readiness | Requires CI runner config to match dev | `docker compose up --build` runs anywhere |
| Rollback | Rebuild from source | Pull previous image tag |

---

## Section 6 — Kubernetes: Production-Grade Orchestration

### 6.1 Cluster topology

DocuMind AI is deployed to a Kubernetes cluster (Minikube for demo; the same manifests
target any CNCF-conformant cluster). The namespace `documind` isolates all resources.

```
Namespace: documind
│
├── Deployments (application services)
│   ├── ingestion-service    (2 replicas — self-healing demo target)
│   ├── extraction-service   (1 replica)
│   ├── validation-service   (1 replica)
│   └── posting-service      (1 replica)
│
├── Deployments (infrastructure)
│   ├── ingestion-db / extraction-db / validation-db / posting-db  (PostgreSQL 16)
│   └── kafka  (KRaft, single broker)
│
├── Services (ClusterIP — internal DNS)
│   └── one per Deployment above
│
├── Ingress (NGINX)
│   └── routes /api/* → ingestion-service:80
│
├── ConfigMaps  (non-secret settings per service)
├── Secrets     (DB credentials, AI provider keys)
└── PersistentVolumeClaims (one per DB + Kafka)
```

### 6.2 Kubernetes manifest coverage (assignment checklist)

| Requirement | Manifest | Status |
|-------------|----------|--------|
| Deployment + Service per service | `k8s/{service}/deployment.yaml` + `service.yaml` | ✅ all 4 |
| ≥ 2 replicas for self-healing demo | `ingestion` Deployment: `replicas: 2` | ✅ |
| ConfigMap for settings | `k8s/{service}/configmap.yaml` | ✅ all 4 |
| Secret for DB credentials | `k8s/secrets.example.yaml` → `db-secret` | ✅ |
| Secret for AI provider | `k8s/extraction/secret.example.yaml` | ✅ |
| Liveness probe | `httpGet /actuator/health/liveness` on each service | ✅ all 4 |
| Readiness probe | `httpGet /actuator/health/readiness` on each service | ✅ all 4 |
| Resource requests + limits | `cpu: 250m/750m`, `memory: 384Mi/768Mi` per container | ✅ all 4 |
| Persistent storage (PVC) for DBs | `k8s/postgres/*-pvc.yaml` + `k8s/kafka/kafka-pvc.yaml` | ✅ all 4 DBs + Kafka |
| Explicit version-tag image refs | `<user>/service:1.0.0` (never `latest`) | ✅ after push |
| Ingress (API Gateway) | `k8s/ingestion/ingress.yaml` | ✅ |
| Namespace | `k8s/namespace.yaml` | ✅ |
| One-command deploy | `kubectl apply -k k8s/` via `kustomize` | ✅ |

### 6.3 Probe strategy

```yaml
readinessProbe:
  httpGet: { path: /actuator/health/readiness, port: 8080 }
  initialDelaySeconds: 20   # wait for Spring context to load
  periodSeconds: 10
livenessProbe:
  httpGet: { path: /actuator/health/liveness, port: 8080 }
  initialDelaySeconds: 30   # allow extra time before first liveness check
  periodSeconds: 15
```

- **Readiness** controls whether the Pod receives traffic from the Service. A Pod
  that is still warming up (e.g. waiting for a DB connection pool) will not receive
  requests until its readiness probe passes.
- **Liveness** restarts a container that has become stuck — e.g. deadlocked threads
  or an unresponsive health endpoint — without restarting the entire Pod.

### 6.4 Service Registry — Kubernetes DNS

DocuMind AI uses **Kubernetes DNS** as its service registry. No separate Consul or
Eureka is deployed. Every Service object registers a stable DNS name:

```
<service-name>.<namespace>.svc.cluster.local
```

Services communicate by short name within the same namespace:

| Caller | Target | DNS name used |
|--------|--------|--------------|
| ingestion-service | extraction-service | `extraction-service:9090` (gRPC) |
| ingestion-service | validation-service | `http://validation-service:8082` |
| validation-service | Kafka | `kafka:9092` |
| posting-service | Kafka | `kafka:9092` |

No IP addresses are hard-coded. If a Pod is rescheduled to a different node its IP
changes, but the Service DNS name stays stable — this is the fundamental guarantee that
makes Kubernetes DNS a service registry.

### 6.5 Persistent storage

Each PostgreSQL instance and Kafka use a `PersistentVolumeClaim`. Without PVCs, a
Pod restart would destroy all data.

```yaml
# Example: ingestion DB PVC
apiVersion: v1
kind: PersistentVolumeClaim
metadata:
  name: ingestion-db-pvc
  namespace: documind
spec:
  accessModes: [ReadWriteOnce]
  resources:
    requests:
      storage: 1Gi
```

The PostgreSQL Deployment mounts this PVC at `/var/lib/postgresql/data`. Data
survives `kubectl delete pod`, node restarts, and rolling updates.

### 6.6 One-command deployment

```bash
# Prerequisites
minikube start
minikube addons enable ingress

# 1. Build and push images (once)
DOCKERHUB_USERNAME=2025sl93039
for svc in ingestion extraction validation posting; do
  docker build -t ${DOCKERHUB_USERNAME}/${svc}-service:1.0.0 ./${svc}-service/
  docker push ${DOCKERHUB_USERNAME}/${svc}-service:1.0.0
done

# 2. Create secrets file from example
cp k8s/secrets.example.yaml k8s/secrets.yaml
# edit k8s/secrets.yaml and fill in real values

# 3. Deploy everything
DOCKERHUB_USERNAME=2025sl93039 ./deploy.sh

# 4. Verify
kubectl get pods -n documind
kubectl get svc,ingress -n documind
```

### 6.7 Zero-downtime rolling updates

The ingestion Deployment uses `RollingUpdate` strategy:

```yaml
strategy:
  type: RollingUpdate
  rollingUpdate:
    maxSurge: 1        # one extra pod created before old one is removed
    maxUnavailable: 0  # no pod is removed until the new one is ready
```

Combined with readiness probes, this guarantees requests are never routed to a
pod that has not yet completed startup. `kubectl set image` triggers a rolling
update; `kubectl rollout undo` reverts it.

---

## Section 8 — Conclusion

DocuMind AI demonstrates that a microservices architecture, when applied with
discipline and the right tooling, can deliver a scalable, resilient, and
reproducible intelligent document processing platform.

**What was achieved:**

The four services — ingestion, extraction, validation and posting — each own a
single responsibility and an independent data store, fulfilling the core
database-per-service pattern. Three communication styles were justified and
implemented: REST for the external boundary and simple internal calls, gRPC for
the latency-sensitive AI-backed extraction path, and Apache Kafka for the
decoupled, durable hand-off from validation to posting.

Two architectural safeguards operate independently. The resilience4j circuit
breaker on the ingestion → extraction gRPC call protects the synchronous request
path: when the AI inference endpoint is slow or unavailable, the breaker opens
and documents are marked `EXTRACTION_PENDING` without stalling threads or
propagating errors to clients. The Kafka dead-letter topic on the
validation → posting consumer handles poison-pill messages, preventing a single
bad record from freezing the entire consumer group.

Docker containerisation reduced the cold-start time from approximately 70 minutes
of manual setup to a single `docker compose up --build` command producing a
repeatable environment. Multi-stage Dockerfiles cut runtime image size to ~180 MB
(vs. ~600 MB for a build-tools-included image) and ensure no source code or build
secrets reach production. All images are versioned with an explicit `1.0.0` tag
and hosted on Docker Hub, making every deployment traceable and rollback
deterministic.

Kubernetes orchestration provides the production-grade guarantees: readiness and
liveness probes prevent traffic from reaching unready containers, persistent
volume claims survive pod restarts without data loss, Kubernetes DNS eliminates
hard-coded IP addresses, and the ReplicaSet controller enforces the desired
replica count — demonstrated by the self-healing demo in which a deleted pod is
replaced automatically within seconds while requests continue to succeed.

**Lessons and trade-offs:**

Microservices add operational overhead — distributed debugging, schema
coordination across four independent databases, and the need for a durable
message broker where a monolith would use a local function call. These costs are
justified here because the pipeline's bottleneck (AI inference) is an external
dependency with unpredictable latency, and isolating it behind a circuit breaker
would not be possible in a monolith without similar complexity. The event-driven
hand-off from validation to posting provides durability and backpressure without
any additional framework.

The provider-agnostic AI client (SAP AI Core primary, OpenAI-compatible fallback,
built-in mock) proved its value during development: the full pipeline ran and was
tested end-to-end using the mock before any AI Core credentials were configured,
and the live demo can fall back to the mock without a code change if AI Core is
unavailable on the day.

**What would be added with more time:**

Horizontal Pod Autoscaler on ingestion-service (scale on CPU when upload volume
spikes), a Prometheus + Grafana monitoring stack (the Spring Boot actuator
metrics endpoint is already present on every service), mutual TLS between
services via a service mesh, and a proper CI/CD pipeline that builds, tests,
pushes images, and updates the Deployment image in one automated flow.

DocuMind AI meets every requirement of the assignment brief: four services with
distinct responsibilities and own data stores, three communication patterns with
justification, two architectural components (circuit breaker + Kafka), full
Kubernetes deployment with probes, resources, PVCs, ConfigMaps and Secrets, a
single-command Docker Compose stack, versioned registry images, and both failure
demonstrations with evidence of the breaker opening and the ReplicaSet healing.
