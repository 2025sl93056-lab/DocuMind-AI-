#!/usr/bin/env python3
"""Build the DocuMind AI demo deck (16:9) with python-pptx."""
import os
from pptx import Presentation
from pptx.util import Inches, Pt
from pptx.dml.color import RGBColor
from pptx.enum.text import PP_ALIGN, MSO_ANCHOR
from pptx.enum.shapes import MSO_SHAPE

ROOT = os.path.dirname(os.path.abspath(__file__))
OUT = os.path.join(ROOT, "DocuMind-AI-Demo.pptx")

# palette
BG     = RGBColor(0x0F, 0x17, 0x2A)
CARD   = RGBColor(0x1E, 0x29, 0x3B)
LINE   = RGBColor(0x33, 0x41, 0x55)
TEXT   = RGBColor(0xE2, 0xE8, 0xF0)
MUTED  = RGBColor(0x94, 0xA3, 0xB8)
ACCENT = RGBColor(0x38, 0xBD, 0xF8)
OK     = RGBColor(0x22, 0xC5, 0x5E)
BAD    = RGBColor(0xEF, 0x44, 0x44)
GRPC   = RGBColor(0xA7, 0x8B, 0xFA)
KAFKA  = RGBColor(0xF5, 0x9E, 0x0B)

prs = Presentation()
prs.slide_width = Inches(13.333)
prs.slide_height = Inches(7.5)
BLANK = prs.slide_layouts[6]
SW, SH = prs.slide_width, prs.slide_height


def slide():
    s = prs.slides.add_slide(BLANK)
    s.background.fill.solid()
    s.background.fill.fore_color.rgb = BG
    return s


def box(s, l, t, w, h, fill=None, line=None, line_w=1.0, radius=True):
    shp = s.shapes.add_shape(
        MSO_SHAPE.ROUNDED_RECTANGLE if radius else MSO_SHAPE.RECTANGLE,
        Inches(l), Inches(t), Inches(w), Inches(h))
    if fill is None:
        shp.fill.background()
    else:
        shp.fill.solid(); shp.fill.fore_color.rgb = fill
    if line is None:
        shp.line.fill.background()
    else:
        shp.line.color.rgb = line; shp.line.width = Pt(line_w)
    shp.shadow.inherit = False
    return shp


def text(s, l, t, w, h, runs, align=PP_ALIGN.LEFT, anchor=MSO_ANCHOR.TOP, space=6):
    """runs: list of paragraphs; each paragraph is list of (txt,size,color,bold)."""
    tb = s.shapes.add_textbox(Inches(l), Inches(t), Inches(w), Inches(h))
    tf = tb.text_frame; tf.word_wrap = True; tf.vertical_anchor = anchor
    for i, para in enumerate(runs):
        p = tf.paragraphs[0] if i == 0 else tf.add_paragraph()
        p.alignment = align; p.space_after = Pt(space)
        for (txt, size, color, bold) in para:
            r = p.add_run(); r.text = txt
            r.font.size = Pt(size); r.font.color.rgb = color
            r.font.bold = bold; r.font.name = "Calibri"
    return tb


def header(s, kicker, title):
    box(s, 0, 0, 13.333, 0.12, fill=ACCENT, radius=False)
    text(s, 0.6, 0.45, 12, 0.5, [[(kicker, 13, ACCENT, True)]])
    text(s, 0.6, 0.8, 12.1, 1.0, [[(title, 30, TEXT, True)]])


def bullets(s, items, top=2.0, left=0.7, width=12.0, size=17, gap=10):
    runs = []
    for it in items:
        if isinstance(it, tuple):
            lead, rest = it
            runs.append([("•  ", size, ACCENT, True), (lead, size, TEXT, True), (rest, size, MUTED, False)])
        else:
            runs.append([("•  ", size, ACCENT, True), (it, size, TEXT, False)])
    text(s, left, top, width, SH.inches - top - 0.5, runs, space=gap)


def table(s, data, l, t, w, col_w, row_h=0.42, header_fill=ACCENT):
    rows, cols = len(data), len(data[0])
    gt = s.shapes.add_table(rows, cols, Inches(l), Inches(t), Inches(w), Inches(row_h * rows)).table
    for ci, cw in enumerate(col_w):
        gt.columns[ci].width = Inches(cw)
    for ri, row in enumerate(data):
        for ci, val in enumerate(row):
            c = gt.cell(ri, ci)
            c.margin_left = Inches(0.08); c.margin_right = Inches(0.06)
            c.margin_top = Inches(0.03); c.margin_bottom = Inches(0.03)
            c.vertical_anchor = MSO_ANCHOR.MIDDLE
            c.fill.solid()
            c.fill.fore_color.rgb = header_fill if ri == 0 else (CARD if ri % 2 else BG)
            p = c.text_frame.paragraphs[0]; p.text = ""
            r = p.add_run(); r.text = str(val)
            r.font.size = Pt(12 if ri == 0 else 11)
            r.font.bold = ri == 0
            r.font.color.rgb = RGBColor(0x06, 0x28, 0x3D) if ri == 0 else TEXT
            r.font.name = "Calibri"
    return gt


# ----------------------------------------------------------------- 1 TITLE
s = slide()
box(s, 0, 0, 13.333, 7.5, fill=BG, radius=False)
box(s, 0, 2.5, 13.333, 0.06, fill=ACCENT, radius=False)
text(s, 0.8, 1.2, 11.7, 1.2, [[("DocuMind AI", 54, TEXT, True)]])
text(s, 0.8, 2.75, 11.7, 1.0, [[("Intelligent Document Processing — a microservices pipeline", 22, ACCENT, False)]])
text(s, 0.8, 3.7, 11.7, 2.4, [
    [("Four services · REST + gRPC + Kafka · Docker + Kubernetes", 16, MUTED, False)],
    [("Core principle: resilience through fault isolation", 16, MUTED, False)],
    [("Scalable Services — Assignment 2", 16, MUTED, False)],
], space=10)
text(s, 0.8, 6.0, 11.9, 1.35, [
    [("Team", 13, ACCENT, True)],
    [("Shruti Uttam Shelar (93096) — Ingestion & Resilience    ·    Subham Chandra (93056) — Extraction & AI", 12.5, MUTED, False)],
    [("Vishist Dixit (93045) — Validation & Messaging    ·    Aryan Kumar Singh (93039) — Platform & DevOps", 12.5, MUTED, False)],
], space=4)

# ----------------------------------------------------------------- 2 PROBLEM
s = slide(); header(s, "01 · Domain & Objective", "The problem we solve")
bullets(s, [
    ("Documents at scale. ", "Invoices, receipts, KYC forms arrive constantly; manual keying is slow and error-prone."),
    ("Automate the capture. ", "Read a document → extract key fields → validate → post to a system of record."),
    ("Do it safely. ", "The AI step is slow and unreliable — a naive monolith would stall or crash whenever it fails."),
    ("Our answer. ", "Four small services, each one job + its own database, wired so one failure can't cascade."),
], top=2.1, gap=16, size=18)

# ----------------------------------------------------------------- 3 CORE PRINCIPLE
s = slide(); header(s, "02 · Core Principle", "Resilience through fault isolation")
bullets(s, [
    ("What it means. ", "The system keeps working (or degrades gracefully) when a part fails; a failure stays contained."),
    ("Isolate the risky step. ", "AI extraction sits behind a circuit breaker + timeout + fallback."),
    ("Decouple the hand-off. ", "validation → posting is an async queue, so a slow/down consumer never blocks the producer."),
    ("No shared state. ", "Database-per-service — no shared schema couples the services' failures together."),
    ("Demonstrated by. ", "Circuit-breaker demo (fallback to EXTRACTION_PENDING) and Kubernetes self-healing."),
], top=2.1, gap=14, size=18)

# ----------------------------------------------------------------- 4 ARCHITECTURE (native)
s = slide(); header(s, "03 · Architecture", "How a document flows")
names = ["Ingestion", "Extraction", "Validation", "Posting"]
subs  = ["orchestrator", "AI extract", "rules", "final record"]
dbs   = ["ingestion_db", "extraction_db", "validation_db", "posting_db"]
bx_w, bx_h, gap = 2.55, 1.5, 0.62
start = 0.65; y = 3.1
# client arrow
text(s, start, y - 0.95, 4.5, 0.4, [[("Client  ──REST──▶", 13, ACCENT, True)]])
for i, nm in enumerate(names):
    x = start + i * (bx_w + gap)
    b = box(s, x, y, bx_w, bx_h, fill=CARD, line=OK if i in (0,) else LINE, line_w=1.5)
    text(s, x + 0.12, y + 0.12, bx_w - 0.24, bx_h - 0.24, [
        [(nm, 16, TEXT, True)],
        [(subs[i], 11, MUTED, False)],
        [(dbs[i], 10, ACCENT, False)],
    ], space=3)
    if i < 3:
        proto = ["gRPC", "REST", "Kafka"][i]
        col = [GRPC, ACCENT, KAFKA][i]
        ax = x + bx_w + 0.02
        text(s, ax, y + 0.35, gap, 0.8, [[(proto, 11, col, True)], [("▶", 18, col, True)]], align=PP_ALIGN.CENTER, space=0)
text(s, 0.65, y + bx_h + 0.5, 12.0, 1.2, [
    [("Synchronous (REST/gRPC) where the caller needs the answer now;  ", 13, MUTED, False),
     ("asynchronous (Kafka) where work can happen later.", 13, MUTED, False)],
    [("Each service owns its own PostgreSQL database.", 13, MUTED, False)],
], space=6)

# ----------------------------------------------------------------- 5 SERVICES TABLE
s = slide(); header(s, "04 · The Four Services", "Single responsibility + own data store")
table(s, [
    ["Service", "Responsibility", "Interface", "Own DB"],
    ["ingestion", "Accept upload, orchestrate pipeline, track status", "REST + gRPC/REST client", "ingestion_db"],
    ["extraction", "Extract fields from the document using AI", "gRPC server", "extraction_db"],
    ["validation", "Apply business rules, publish valid docs", "REST + Kafka producer", "validation_db"],
    ["posting", "Consume validated docs, write final record", "Kafka consumer + REST", "posting_db"],
], l=0.6, t=2.3, w=12.1, col_w=[1.8, 5.4, 3.1, 1.8], row_h=0.78)
text(s, 0.6, 6.4, 12, 0.6, [[("Every service also exposes /actuator/health for liveness & readiness.", 13, MUTED, False)]])

# ----------------------------------------------------------------- 6 COMMUNICATION
s = slide(); header(s, "05 · Communication", "Why each style — and failure behaviour")
table(s, [
    ["From → To", "Style", "Sync/Async", "Why", "On failure"],
    ["client → ingestion", "REST", "sync", "Universal, browser/curl-friendly upload", "HTTP status codes"],
    ["ingestion → extraction", "gRPC", "sync", "Hot path: typed contract, binary, low latency", "Circuit breaker → fallback"],
    ["ingestion → validation", "REST", "sync", "Caller needs the pass/fail answer now", "Caught; left at EXTRACTED"],
    ["validation → posting", "Kafka", "async", "Decouple + durable + replayable", "Retry 3× → dead-letter topic"],
], l=0.5, t=2.3, w=12.3, col_w=[2.7, 1.1, 1.3, 4.3, 2.9], row_h=0.8)

# ----------------------------------------------------------------- 7 COMPONENTS
s = slide(); header(s, "06 · Architectural Components", "Brief asked for 2 — we implemented all 4")
table(s, [
    ["Component", "Our implementation", "What it does"],
    ["API Gateway", "Kubernetes Ingress (NGINX)", "Single entry point; routes external traffic to ingestion only"],
    ["Service Registry", "Kubernetes DNS", "Services reached by name (extraction-service:9090), not IP"],
    ["Message Queue", "Apache Kafka (KRaft)", "Async producer/consumer; dead-letter topic for failures"],
    ["Circuit Breaker", "resilience4j", "Isolates the AI call; fallback when it fails"],
], l=0.6, t=2.3, w=12.1, col_w=[2.6, 3.6, 5.9], row_h=0.8)

# ----------------------------------------------------------------- 8 CIRCUIT BREAKER
s = slide(); header(s, "07 · Resilience — Circuit Breaker", "ingestion → extraction (resilience4j)")
bullets(s, [
    ("Three states. ", "CLOSED (normal) → OPEN (fast-fail with fallback) → HALF-OPEN (trial calls) → CLOSED."),
    ("Threshold. ", "Opens at ≥ 50% failures over a 10-call sliding window."),
    ("Timeout. ", "2-second per-call gRPC deadline (15s when using the slower real AI); a timeout counts as a failure."),
    ("Reset. ", "Stays OPEN 10s, then 3 half-open trial calls decide close vs. reopen."),
    ("Fallback. ", "Document marked EXTRACTION_PENDING instead of hanging — graceful degradation."),
], top=2.1, gap=14, size=18)

# ----------------------------------------------------------------- 9 KAFKA
s = slide(); header(s, "08 · Message Queue — Kafka", "Async, durable, decoupled")
bullets(s, [
    ("Topic. ", "validation publishes to doc.validated; posting consumes it."),
    ("Consumer group + offset. ", "posting tracks its read position; commits the offset only after a successful write."),
    ("At-least-once + idempotent. ", "documentId is the primary key, so a redelivery overwrites — never duplicates."),
    ("Dead-letter topic. ", "Fails 3× → routed to doc.validated-dlt; the main flow keeps moving."),
    ("KRaft mode. ", "Kafka runs without ZooKeeper — simpler single-broker setup."),
], top=2.1, gap=13, size=18)

# ----------------------------------------------------------------- 10 DOCKER
s = slide(); header(s, "09 · Docker", "Containerise & make deployment repeatable")
bullets(s, [
    ("Multi-stage Dockerfile. ", "Build on JDK+Maven image, ship on tiny JRE-Alpine (~180 MB, non-root)."),
    ("Docker Compose. ", "One command starts 4 services + 4 DBs + Kafka, with health-based start order, a shared network, named volumes and a .env file."),
    ("Registry. ", "Images pushed with explicit version tags (:1.0.0, never latest); same tags used in Kubernetes."),
    ("Before vs after. ", "Manual multi-step setup (~70 min, 'works on my machine') → one command (~10 min), identical everywhere."),
], top=2.1, gap=15, size=18)

# ----------------------------------------------------------------- 11 KUBERNETES
s = slide(); header(s, "10 · Kubernetes", "Production-grade orchestration")
bullets(s, [
    ("Deployment + Service per service. ", "ingestion runs 2 replicas (self-healing target)."),
    ("Self-healing. ", "The Deployment's ReplicaSet restores the desired pod count if a pod dies."),
    ("Probes. ", "Liveness (restart if stuck) + readiness (hold traffic until ready, incl. DB)."),
    ("Config & secrets. ", "ConfigMaps for settings; Secrets for DB + AI credentials."),
    ("Persistence. ", "PVCs for all 4 databases and Kafka — data survives restarts."),
    ("Gateway + discovery. ", "NGINX Ingress + Kubernetes DNS; applied via kustomize."),
], top=2.0, gap=11, size=17)

# ----------------------------------------------------------------- 12 AI
s = slide(); header(s, "11 · AI Integration", "Provider-agnostic, switch by config")
bullets(s, [
    ("One client, three providers. ", "mock · SAP AI Core (OAuth2) · any OpenAI-compatible endpoint (e.g. Groq)."),
    ("No code change. ", "Selected by AI_PROVIDER / AI_MOCK environment variables."),
    ("Mock default. ", "Deterministic, zero-credential demo safety net."),
    ("Robustness. ", "Timeout + retry; response fence-stripping; field-name normalization (Vendor→vendor, TotalDue→amount)."),
], top=2.1, gap=15, size=18)

# ----------------------------------------------------------------- 13 FAILURE DEMOS
s = slide(); header(s, "12 · Failure Demonstrations", "What we will show live")
bullets(s, [
    ("(a) Circuit breaker. ", "Healthy → stop extraction → send requests → breaker OPENS → fallback EXTRACTION_PENDING → restart → recovers. (50% / 2s / 10s / 3 trials.)"),
    ("(b) Kubernetes self-healing. ", "kubectl get pods -w → delete an ingestion pod → ReplicaSet recreates it while requests still succeed via the 2nd replica."),
    ("Evidence. ", "Screenshots with the command visible; the live test console shows the pipeline turning red then green."),
], top=2.1, gap=16, size=18)

# ----------------------------------------------------------------- 14 DECISIONS
s = slide(); header(s, "13 · Architecture Decisions", "Three key choices")
bullets(s, [
    ("Database-per-service. ", "Independence; no shared-schema coupling; scale/fail in isolation."),
    ("gRPC internally, REST at the edge. ", "Typed + fast inside; simple + universal outside."),
    ("Async Kafka for validation → posting. ", "Decoupling, durability, replay; posting can be down without data loss."),
    ("(+) Circuit breaker on the AI path; versioned images for reproducible deploys.", ""),
], top=2.1, gap=16, size=18)

# ----------------------------------------------------------------- 15 LIVE CONSOLE (image)
s = slide(); header(s, "14 · Live Demo", "The test console — watch the pipeline in real time")
img = os.path.join(ROOT, "pipeline-flow-screenshot.png")
if os.path.exists(img):
    try:
        from PIL import Image
        iw, ih = Image.open(img).size
    except Exception:
        iw, ih = 2400, 2668  # fallback if Pillow is unavailable
    h_in = 4.9
    w_in = h_in * iw / ih
    s.shapes.add_picture(img, Inches((13.333 - w_in) / 2), Inches(2.15), height=Inches(h_in))
text(s, 0.6, 7.05, 12, 0.4, [[("Paste an invoice → RECEIVED → EXTRACTED → VALIDATED → POSTED, with protocol-labelled hops.", 12, MUTED, False)]])

# ----------------------------------------------------------------- 16 CONCLUSION
s = slide(); header(s, "15 · Conclusion", "What we delivered")
bullets(s, [
    ("4 microservices, single responsibility, database-per-service, documented APIs + /health.", ""),
    ("All 3 communication styles (REST, gRPC, Kafka), each justified with failure behaviour.", ""),
    ("All 4 architectural components (Gateway, Registry, Queue, Circuit Breaker).", ""),
    ("Docker (multi-stage, Compose, registry) + Kubernetes (probes, PVCs, replicas, secrets).", ""),
    ("Two failure demos + a provider-agnostic AI integration + a live pipeline console.", ""),
], top=2.1, gap=15, size=18)
text(s, 0.7, 6.7, 12, 0.5, [[("Thank you — questions?", 20, ACCENT, True)]])

prs.save(OUT)
print("saved", OUT, "slides:", len(prs.slides._sldIdLst))
