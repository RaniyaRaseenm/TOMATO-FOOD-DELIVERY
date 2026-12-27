# TOMATO — Real-Time Food Delivery Platform

**TOMATO** is a production-style full-stack real-time food delivery platform built with a **Java 21 / Spring Boot 3.4.5** backend (**PostgreSQL 16**, **Redis 7**, **Flyway**, **Spring Security + JWT**, **SSE**, **JUnit 5 / Mockito**, **Docker**) and a **React 18 / TypeScript / Vite / Tailwind CSS v4** frontend packaged for Android via **Capacitor**.

Designed around a single-city target scale of **50,000 orders/day**, it goes beyond basic CRUD to solve real backend engineering problems:
- **Concurrency safety:** preventing two riders from accepting the same order simultaneously and enforcing rider carrying capacity atomically.
- **Frequent GPS ingestion:** storing opt-in rider GPS pings (every 20 seconds in the current frontend) in Redis GEO with 60-second offline detection instead of hammering PostgreSQL.
- **Asynchronous dispatch:** decoupling `READY` order transitions from rider matching with durable PostgreSQL jobs + Redis Streams.
- **Real-time tracking:** pushing live rider location, order status, and dynamic Haversine ETA over SSE + Redis Pub/Sub.
- **Webhook integrity:** verifying HMAC-SHA256 signatures, replay windows, and idempotency before unlocking order acceptance.
- **Grounded AI support:** answering customer order questions strictly from verified backend facts with zero hallucination and an optional OpenAI-compatible LLM adapter.

---

## Architecture & Tech Stack

```text
Clients (Customer / Restaurant / Rider / Payment Webhook / Support)
        │
        ▼
Spring Boot 3 REST & SSE API (Java 21, Spring Security + JWT)
        ├── PostgreSQL 16 (Flyway V1–V4: users, catalog, orders, history, dispatch, payments, idempotency)
        └── Redis 7 (GEO, heartbeat TTL, last-ping ZSET, Streams, Pub/Sub)
```

| Layer | Technology |
| --- | --- |
| Language & Runtime | Java 21 (LTS) |
| Framework | Spring Boot 3.4.5 (Web, Validation, Data JPA, Data Redis, Security, Actuator) |
| Security | Stateless HS256 JWT (`jjwt 0.12.6`), BCrypt, `@PreAuthorize`, ownership checks |
| Database & Migrations | PostgreSQL 16 + Flyway (`V1`–`V4`) + Hibernate (`ddl-auto: validate`) |
| Caching / GEO / Queue / PubSub | Redis 7 (AOF enabled) via Lettuce |
| Live Tracking | SSE (`SseEmitter`) + Redis Pub/Sub (`order:tracking:<orderId>`) |
| AI Support | Grounded deterministic responder + optional Java 21 `HttpClient` OpenAI-compatible LLM client (no extra dependencies) |
| Testing | JUnit 5, Mockito, AssertJ, Spring MockMvc, real PostgreSQL & Redis integration/concurrency tests |
| Packaging & Containers | Maven Wrapper (`mvnw` / `mvnw.cmd`, Maven 3.9.16), multi-stage `Dockerfile`, `docker-compose.yml` |

Detailed beginner-friendly design notes live under [learning-docs/](learning-docs/).

---

## Feature Checklist (M1–M7)

| Module | Feature | Status |
| --- | --- | --- |
| **M1** | JWT authentication, 4 roles (`CUSTOMER`, `RESTAURANT`, `RIDER`, `ADMIN`), BCrypt, blocked `ADMIN` self-register, ownership/IDOR checks, restaurant & menu catalog | Verified |
| **M2** | Order state machine (`PLACED -> ACCEPTED -> READY -> PICKED_UP -> DELIVERED` + transactional cancellation rules), payment-before-accept gate, scoped `Idempotency-Key` | Verified |
| **M3** | Rider GPS pings (`POST /api/riders/location`; current frontend Auto GPS is opt-in every 20s), Redis GEO + 60s heartbeat TTL + ZSET offline detection, availability toggle, admin nearby search | Verified |
| **M4** | Automatic rider dispatch via durable `dispatch_jobs` + Redis Streams (`dispatch:stream`), 30s offer timeout, `120s` expired-offer cooldown (max `3` expired offers per rider per order), rejection fallback, radius expansion, 3-layer concurrency defense (`orders -> offers -> riders` lock, conditional SQL, partial unique indexes), carrying capacity | Verified |
| **M5** | Real-time tracking SSE stream (`GET /api/orders/{orderId}/track`) + JSON snapshot, Redis Pub/Sub fan-out with local fallback, dynamic Haversine ETA, JSON error handling for SSE requests | Verified |
| **M6** | Signed payment webhook (`POST /api/payments/webhook`), raw-body constant-time HMAC-SHA256, `±300s` replay window, fail-closed secret, idempotent duplicate `event_id` (`200 OK`), `V4` single-`SUCCEEDED`-per-order index | Verified |
| **M7** | Grounded AI customer support (`POST /api/support/ask`), ownership-first RBAC, privacy-safe `SupportFactsResponse`, factual `delayReasons`, deterministic `GroundedSupportResponder`, optional `OpenAiCompatibleLlmClient` with timeouts & fact validation, prompt-injection blocking | Verified |

---

## Prerequisites

- **Java 21 (JDK 21)** — ensure `JAVA_HOME` points to a JDK 21 installation.
  - On Windows PowerShell (if your default `java` on `PATH` is older, e.g., JDK 17):
    ```powershell
    $env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot"
    ```
- **Docker & Docker Compose** (for PostgreSQL 16, Redis 7, and containerized app startup).
- **Maven:** not required globally — use the included Maven Wrapper (`.\mvnw.cmd` on Windows, `./mvnw` on Linux/macOS), configured for Maven `3.9.16`.

> **Port Note:** Local verification uses host port **`8081`** (instead of `8080`) to avoid colliding with an existing service on port `8080`. The container listens on internal port `8080` and publishes `${SERVER_PORT:-8081}:8080`.

---

### Verified Deployment Status (Phase 8)

- **Docker Compose config:** Valid (`docker compose config --quiet` exited `0`).
- **Docker image:** `tomato-food-delivery-app:latest` (`2f140ddb141b`, `428MB`), built `2026-12-24 22:56:31 +0530 IST`.
- **Running containers:** `tomato-app` (`healthy`, non-root user `tomato`, `RestartCount=0`, `8081->8080`), `tomato-postgres` (`postgres:16-alpine`, `healthy`, `5432`), `tomato-redis` (`redis:7-alpine`, `healthy`, `6379`).
- **Health endpoints:** `GET http://localhost:8081/api/health` -> `HTTP 200` (`UP`: PostgreSQL + Redis); `GET http://localhost:8081/actuator/health` -> `HTTP 200` (`UP`: `db`, `redis 7.4.12`, `diskSpace`, `ping`, `ssl`).
- **Database migrations:** Flyway `V1`–`V4` applied and validated (`1:t, 2:t, 3:t, 4:t`).

---

## Quick Start

### Option A: Run the Full Stack with Docker Compose (Recommended)

1. Start PostgreSQL, Redis, and the Spring Boot application container (mapped to host port `8081`):
   ```bash
   docker compose up --build -d
   ```
2. Check container health:
   ```bash
   docker compose ps
   curl http://localhost:8081/api/health
   ```
3. View application logs:
   ```bash
   docker compose logs -f app
   ```
4. Stop containers without deleting database volumes:
   ```bash
   docker compose down
   ```

*(Optional)* Copy `.env.example` to `.env` to override settings locally. Never commit `.env` or real secrets.

### Option B: Run the Local JAR Against Docker PostgreSQL & Redis (Port 8081)

1. Start only PostgreSQL and Redis:
   ```bash
   docker compose up -d postgres redis --wait
   ```
2. Package the JAR with Maven Wrapper (JDK 21):
   ```powershell
   # Windows PowerShell
   $env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot"
   .\mvnw.cmd package -DskipTests
   ```
   ```bash
   # Linux / macOS
   ./mvnw package -DskipTests
   ```
3. Start the application on port `8081`:
   ```powershell
   & "$env:JAVA_HOME\bin\java.exe" -jar target/tomato-food-delivery-0.1.0-SNAPSHOT.jar --server.port=8081
   ```
   ```bash
   java -jar target/tomato-food-delivery-0.1.0-SNAPSHOT.jar --server.port=8081
   ```
4. Verify health:
   ```bash
   curl http://localhost:8081/api/health
   ```

---

## Environment Variables

All defaults live in `src/main/resources/application.yml` and safe templates live in `.env.example`.

| Variable | Default (Dev) | Purpose |
| --- | --- | --- |
| `SERVER_PORT` | `8081` (Compose host port) | Host port mapped to container port `8080` |
| `SPRING_PROFILES_ACTIVE` | `default` | Set to `prod` in production (enforces non-placeholder secrets, disables SQL formatting & detailed health output) |
| `POSTGRES_DB` / `POSTGRES_USER` / `POSTGRES_PASSWORD` | `tomato` / `tomato` / `tomato_local_dev_password` | PostgreSQL container credentials |
| `SPRING_DATASOURCE_URL` | `jdbc:postgresql://localhost:5432/tomato` | JDBC URL (`postgres:5432` inside Docker network) |
| `SPRING_DATA_REDIS_HOST` / `SPRING_DATA_REDIS_PORT` | `localhost` / `6379` | Redis host/port (`redis:6379` inside Docker network) |
| `JWT_SECRET` | dev placeholder *(blocked in `prod`)* | HS256 signing key (`>= 32` bytes required) |
| `JWT_EXPIRATION_MS` | `86400000` | JWT TTL in milliseconds (24h) |
| `ADMIN_BOOTSTRAP_ENABLED` | `false` | Set `true` with email/password to bootstrap an `ADMIN` account |
| `ADMIN_BOOTSTRAP_EMAIL` / `ADMIN_BOOTSTRAP_PASSWORD` | `admin@tomato.local` / *(empty)* | Bootstrapped admin credentials |
| `ADMIN_BOOTSTRAP_FULL_NAME` | `Tomato Admin` | Bootstrapped admin display name |
| `TOMATO_SEED_ENABLED` | `true` (`false` in `prod`) | Seeds 2 demo restaurants & 7 menu items idempotently |
| `SEED_DEMO_OWNER_PASSWORD` | `demo_restaurant_local_password` | Password for seeded demo restaurant owners |
| `ORDER_REQUIRE_PAYMENT_BEFORE_ACCEPT` | `true` | Blocks `PLACED -> ACCEPTED` until payment is `SUCCEEDED` |
| `ORDER_IDEMPOTENCY_TTL_HOURS` | `24` | Retention window for `idempotency_keys` |
| `RIDER_MAX_CAPACITY_DEFAULT` | `2` | Default max active orders per rider |
| `RIDER_OFFLINE_THRESHOLD_SECONDS` | `60` | Silence cutoff before rider is marked `OFFLINE` |
| `RIDER_OFFLINE_CHECK_INTERVAL_MS` | `10000` | Offline sweep interval |
| `DISPATCH_OFFER_TIMEOUT_SECONDS` | `30` | Rider offer expiry window |
| `DISPATCH_INITIAL_RADIUS_KM` / `STEP` / `MAX` | `5.0` / `5.0` / `20.0` | Expanding GEO search radius |
| `DISPATCH_GEO_CANDIDATE_LIMIT` | `50` | Max nearby candidates fetched per attempt |
| `TOMATO_CORS_ALLOWED_ORIGINS` | `https://localhost,http://localhost:5173` | Comma-separated allowed CORS origins for `/api/**` |
| `DISPATCH_RETRY_BACKOFF_SECONDS` / `MAX` | `10` / `60` | Retry backoff bounds |
| `DISPATCH_RECOVERY_INTERVAL_MS` | `2000` | Durable job recovery & expiry sweep interval |
| `DISPATCH_STREAM_POLL_INTERVAL_MS` / `ENABLED` | `1000` / `true` | Redis Streams consumer settings |
| `DISPATCH_EXPIRED_OFFER_COOLDOWN_SECONDS` | `120` | Cooldown before a rider with an `EXPIRED` offer becomes eligible again for the same order |
| `DISPATCH_MAX_EXPIRED_OFFERS_PER_RIDER` | `3` | Maximum `EXPIRED` offers per rider per order before permanent exclusion (`1` disables re-offering) |
| `TRACKING_AVERAGE_SPEED_KMH` | `25.0` | Speed assumption for Haversine ETA |
| `TRACKING_ROAD_DISTANCE_FACTOR` | `1.3` | Straight-line to road distance multiplier |
| `TRACKING_PICKUP_BUFFER_MINUTES` | `3` | Buffer added before pickup |
| `TRACKING_SSE_TIMEOUT_MS` / `HEARTBEAT_INTERVAL_MS` | `300000` / `25000` | SSE stream lifecycle settings |
| `TRACKING_MAX_EMITTERS_PER_ORDER` | `50` | Max concurrent SSE listeners per order |
| `TRACKING_PUBSUB_ENABLED` | `true` | Enables Redis Pub/Sub tracking fan-out |
| `PAYMENT_WEBHOOK_SECRET` | dev placeholder *(blocked in `prod`)* | HMAC-SHA256 webhook shared secret (`>= 32` bytes required in `prod`) |
| `PAYMENT_WEBHOOK_MAX_AGE_SECONDS` | `300` | Timestamp replay window (`±300s`) |
| `TOMATO_DEMO_PAYMENTS_ENABLED` | `false` | Optional **DEMO-only** simulated payment endpoint (`POST /api/orders/{id}/payment/demo`); keep `false` outside controlled demos |
| `AI_PROVIDER_TYPE` | `none` | `none` (fallback) or `openai` / `openai-compatible` |
| `AI_PROVIDER_API_KEY` | *(empty)* | Optional LLM API key |
| `AI_PROVIDER_BASE_URL` | *(empty)* | Optional base URL (e.g. `https://api.openai.com/v1`) |
| `AI_PROVIDER_MODEL` | *(empty)* | Optional model name |

### Production Profile (`SPRING_PROFILES_ACTIVE=prod`)

When running with `prod`, `application-prod.yml` and `ProductionSecurityValidator` enforce:
- `JWT_SECRET` and `PAYMENT_WEBHOOK_SECRET` must be provided, `>= 32` bytes, and must **not** match known development placeholders.
- `hibernate.format_sql: false`.
- `management.endpoint.health.show-details: never` (with Kubernetes-style probes enabled).
- Demo restaurant seeding disabled by default (`TOMATO_SEED_ENABLED=false`).

---

## Database Migrations & Redis Usage

**Flyway migrations** (`src/main/resources/db/migration/`, validated against `ddl-auto: validate`):
- `V1__initial_schema.sql` — 11 core tables (`users`, `restaurants`, `menu_items`, `riders`, `orders`, `order_items`, `order_status_history`, `dispatch_offers`, `payments`, `webhook_events`, `idempotency_keys`), `chk_rider_capacity`, and `ux_dispatch_offers_one_accepted_per_order`.
- `V2__scope_idempotency_key_uniqueness.sql` — scopes idempotency uniqueness to `(user_id, endpoint, idempotency_key)`.
- `V3__dispatch_tracking.sql` — durable `dispatch_jobs` table and `ux_dispatch_offers_one_pending_per_order`.
- `V4__payment_uniqueness_guard.sql` — `ux_payments_one_succeeded_per_order` partial unique index.

**Redis keys & channels:**
- `riders:geo` (GEO), `rider:heartbeat:{riderId}` (60s TTL), `riders:last_ping` (ZSET)
- `dispatch:stream` (Stream, consumer group `dispatch-workers`)
- `dispatch:excluded:{orderId}` (Set, 24h TTL — best-effort mirror; PostgreSQL `dispatch_offers` is authoritative)
- `order:tracking:{orderId}` (Pub/Sub channel)
- *Note:* Spring Data Redis repository scanning is explicitly disabled (`spring.data.redis.repositories.enabled: false` in `application.yml`) because all Redis access uses `StringRedisTemplate` / `RedisConnectionFactory` directly.

### M4 Dispatch Recovery Architecture

- **Source of truth:** PostgreSQL `dispatch_jobs` and `dispatch_offers` are the durable source of truth for dispatch state, retry scheduling, and excluded riders.
- **Controlled expired-offer redispatch:** `PENDING`, `ACCEPTED`, and `REJECTED` offers remain permanently excluded for that order. `EXPIRED` offer rows are preserved as audit history and re-opened only after `DISPATCH_EXPIRED_OFFER_COOLDOWN_SECONDS` (default `120s`), capped at `DISPATCH_MAX_EXPIRED_OFFERS_PER_RIDER` (default `3`) expired offers per rider per order.
- **Redis Streams role:** `dispatch:stream` is strictly a best-effort, low-latency dispatch notification trigger published after database commit; lost or unacknowledged stream messages do not lose dispatch work.
- **Durable recovery sweeps:** `DispatchRecoveryJob.runRecoverySweep()` expires overdue `PENDING` offers and retries due `dispatch_jobs` (`PENDING` / `WAITING_FOR_RIDER`) from PostgreSQL every `2s` (`DISPATCH_RECOVERY_INTERVAL_MS`), even when Redis Stream messages are missed or unacknowledged.
- **No Redis PEL reclaim required:** `DispatchStreamService.readPendingMessages()` reads new unread entries (`ReadOffset.lastConsumed()` / `>`); `XAUTOCLAIM`/`XCLAIM` PEL reclaim is intentionally not required by the current architecture because PostgreSQL recovery owns durable retries.
- **Duplicate & race protection:** Canonical PostgreSQL pessimistic row locks (`orders -> dispatch_jobs` / `orders -> dispatch_offers -> riders`), atomic conditional SQL updates, and database constraints (`ux_dispatch_offers_one_pending_per_order`, `ux_dispatch_offers_one_accepted_per_order`, `ux_dispatch_offers_order_rider_pending`, `chk_rider_capacity`) prevent duplicate offers and concurrent double-acceptance.
- **Redis GEO dependency:** PostgreSQL recovery does not replace Redis GEO — `riderLocationRedisRepository.findNearby` is still required for rider proximity lookup. During a Redis outage, `DispatchEngine` records backoff (`WAITING_FOR_RIDER` / `REDIS_UNAVAILABLE`) in `dispatch_jobs` and retries until Redis is available again.

---

## Frontend & User Roles (`frontend/`)

The web and Android frontend is built with **React 18**, **TypeScript**, **Vite**, **Tailwind CSS v4**, **React Router**, **TanStack Query**, **Zustand**, **Leaflet**, and **Capacitor** (`frontend/capacitor.config.ts`, `frontend/android/`).

| Role | Route(s) | Capabilities |
| --- | --- | --- |
| **Customer** | `/customer`, `/customer/restaurants/:id`, `/customer/checkout`, `/customer/orders`, `/customer/orders/:id/track`, `/customer/support` | Register/login, browse open restaurants & menus, cart & idempotent checkout, order history/details, live SSE map tracking with ETA, grounded AI order support |
| **Restaurant** | `/restaurant` | Manage own restaurants & open/closed status, manage menu items & availability, accept/mark-ready paid orders, inspect dispatch offers per order |
| **Rider** | `/rider` | Toggle online/offline availability & view carrying capacity, send manual or opt-in Auto GPS pings (every 20s), accept/reject 30s dispatch offers, mark orders picked up & delivered |
| **Admin** | `/admin` | Strictly read-only console: backend/PostgreSQL/Redis health, real operational counts, user directory, restaurants & menus, orders & status histories, nearby active rider radar, per-order payment & dispatch lookup |

**Run the frontend locally:**
```powershell
cd frontend
npm install
npm run dev
```
By default, leave `VITE_API_BASE_URL` empty in local development so Vite proxies `/api` requests to `http://localhost:8081`. For Android APK builds (`npx cap sync android`), set `VITE_API_BASE_URL` to a reachable **HTTPS** backend URL before running `npm run build` (CORS allows `https://localhost` and `http://localhost:5173`).

---

## API Overview

Base URL (local verification): `http://localhost:8081`

| Module | Method & Path | Access |
| --- | --- | --- |
| Health | `GET /api/health`, `GET /actuator/health` | Public |
| M1 Auth | `POST /api/auth/register`, `POST /api/auth/login` | Public (`ADMIN` self-register blocked) |
| M1 Profile/Admin | `GET /api/auth/me`, `GET /api/admin/users` | Authenticated / `ADMIN` |
| Catalog | `GET /api/restaurants`, `GET /api/restaurants/{id}`, `GET /api/restaurants/{id}/menu` | Authenticated |
| Catalog Write | `GET /api/restaurants/my`, `POST /api/restaurants`, `PUT /api/restaurants/{id}`, `POST /api/restaurants/{id}/menu`, `PUT /api/restaurants/{id}/menu/{itemId}` | Owning `RESTAURANT` / `ADMIN` |
| M2 Orders | `POST /api/orders` (`Idempotency-Key`), `GET /api/orders/my`, `GET /api/orders/{id}`, `GET /api/orders/{id}/history` | Role + ownership |
| M2 Transitions | `PATCH /api/orders/{id}/accept`, `/ready`, `/pickup`, `/deliver`, `/cancel` | State-machine + role + ownership |
| M3 Riders | `POST /api/riders/location`, `PATCH /api/riders/availability`, `GET /api/riders/me`, `GET /api/riders/nearby` | `RIDER` / `ADMIN` (`/nearby`) |
| M4 Dispatch | `GET /api/riders/offers`, `GET /api/offers/{offerId}`, `POST /api/offers/{offerId}/accept`, `POST /api/offers/{offerId}/reject`, `GET /api/orders/{id}/dispatch-offers` | Target `RIDER` / owning `RESTAURANT` / `ADMIN` |
| M5 Tracking | `GET /api/orders/{orderId}/track` (SSE), `GET /api/orders/{orderId}/track/snapshot` (JSON) | Owning `CUSTOMER` / `ADMIN` |
| M6 Payments | `POST /api/payments/webhook` (HMAC-SHA256 headers), `GET /api/orders/{orderId}/payment`, `GET /api/payments/demo-status`, `POST /api/orders/{orderId}/payment/demo` | Signed webhook / owner / `ADMIN` / authenticated (`demo-status`) / owning `CUSTOMER` (opt-in demo only) |
| M7 AI Support | `POST /api/support/ask` | Owning `CUSTOMER` / `ADMIN` |

Full endpoint details and error shapes: [learning-docs/04_API_Documentation.md](learning-docs/04_API_Documentation.md).

---

## Running Tests

Ensure PostgreSQL (`localhost:5432`) and Redis (`localhost:6379`) are running first (integration and concurrency tests hit real PostgreSQL and Redis):

```powershell
# Windows PowerShell
docker compose up -d postgres redis --wait
$env:JAVA_HOME = "C:\Program Files\Eclipse Adoptium\jdk-21.0.13.10002-hotspot"
.\mvnw.cmd test
```

```bash
# Linux / macOS
docker compose up -d postgres redis --wait
./mvnw test
```

**Latest verified test result (commit `a9fb34c`, JDK 21.0.13.1, Maven Wrapper):** **`200/200` tests passed across `46` test files** (`0` failures, `0` errors, `0` skipped — includes unit, security WebMvc, production datasource config, controlled expired-offer redispatch, and real PostgreSQL/Redis concurrency integration tests). See [learning-docs/12_Testing_and_Concurrency.md](learning-docs/12_Testing_and_Concurrency.md) for the historical test matrix.

---

## Evaluator Test Accounts

No production passwords or pre-created evaluator credentials are committed to this repository. Use the supported registration and bootstrap flows:

- **`CUSTOMER`, `RESTAURANT`, and `RIDER` accounts:** Self-register directly via the web UI or `POST /api/auth/register` with `role` set to `"CUSTOMER"`, `"RESTAURANT"`, or `"RIDER"`. (Self-registration as `"ADMIN"` is intentionally blocked with `403 Forbidden`.)
- **Optional local demo restaurants:** When `TOMATO_SEED_ENABLED=true` (local dev default; `false` in `prod`), `SampleDataSeeder` creates two demo restaurant owner accounts (`abc.owner@tomato.local` and `spice.owner@tomato.local`) using `SEED_DEMO_OWNER_PASSWORD` (default local-dev placeholder in `.env.example`).
- **`ADMIN` account:** Provisioned once via environment variables using `AdminBootstrapRunner` — temporarily set `ADMIN_BOOTSTRAP_ENABLED=true`, an unused `ADMIN_BOOTSTRAP_EMAIL`, a strong `ADMIN_BOOTSTRAP_PASSWORD` (`>= 8` characters), and optional `ADMIN_BOOTSTRAP_FULL_NAME`; start the backend once; then set `ADMIN_BOOTSTRAP_ENABLED=false` and clear `ADMIN_BOOTSTRAP_PASSWORD`. Existing non-`ADMIN` accounts are never promoted or overwritten.

---

## End-to-End Demo Workflow

1. Check `GET http://localhost:8081/api/health` -> `200 UP` (PostgreSQL + Redis `UP`).
2. Register `CUSTOMER`, `RESTAURANT`, and `RIDER` accounts via `POST /api/auth/register` (confirm `role: "ADMIN"` returns `403`).
3. Create a restaurant & menu item (or browse seeded `ABC Restaurant` / `Spice Route Kitchen`).
4. Place an order via `POST /api/orders` with `Idempotency-Key` (replay returns the same order with `Idempotency-Replayed: true`).
5. Try `PATCH /api/orders/{id}/accept` before payment -> `409 Conflict`.
6. Send a signed webhook (`X-Webhook-Signature`, `X-Webhook-Timestamp`, `X-Webhook-Event-Id`) to `POST /api/payments/webhook` -> `200 OK` (tampered signature or stale timestamp -> `401`; duplicate `eventId` -> idempotent `200 OK` with `duplicate: true`).
7. Restaurant calls `PATCH /api/orders/{id}/accept` then `PATCH /api/orders/{id}/ready` (triggers async dispatch).
8. Rider goes online (`PATCH /api/riders/availability`) and pings GPS (`POST /api/riders/location`).
9. Rider checks `GET /api/riders/offers` and accepts via `POST /api/offers/{offerId}/accept` (race-safe).
10. Customer opens `GET /api/orders/{id}/track` (SSE) or `/track/snapshot` to watch live coordinates and ETA as the rider pings closer.
11. Rider calls `PATCH /api/orders/{id}/pickup` and `PATCH /api/orders/{id}/deliver`.
12. Customer calls `POST /api/support/ask` with *"Where is my order?"*, *"When will my order arrive?"*, *"Why is my delivery late?"*, *"Show order history"*, or a prompt-injection test — inspect both `answer` and verified `facts`.

---

## Known Limitations & Future Improvements

- **Payments (M6 scope):** M6 implements **signed HMAC-SHA256 payment webhooks** (`POST /api/payments/webhook`) and read-only payment status lookup (`GET /api/orders/{orderId}/payment`). **Real Razorpay / UPI / card checkout is not implemented.** With `ORDER_REQUIRE_PAYMENT_BEFORE_ACCEPT=true`, orders stay `PENDING` until a valid signed webhook marks payment `SUCCEEDED`.
- **Optional Demo Payment Mode (`TOMATO_DEMO_PAYMENTS_ENABLED`):** Disabled (`false`) by default. When explicitly enabled for **controlled demonstrations only** (never for real commercial transactions), owning `CUSTOMER` accounts see a **Simulate Demo Payment** button on `PLACED`/`PENDING` orders (`POST /api/orders/{orderId}/payment/demo`, status check `GET /api/payments/demo-status`). Simulated payments are explicitly marked `demo_pay_<orderId>` (`DEMO` badge), charge no real money, preserve `ORDER_REQUIRE_PAYMENT_BEFORE_ACCEPT`, and never weaken or expose `PAYMENT_WEBHOOK_SECRET` / `WebhookSignatureVerifier`.
- **ETA model:** Uses Haversine straight-line distance with a configurable road multiplier (`1.3×`) and average speed (`25 km/h`) rather than live traffic/turn-by-turn routing.
- **AI support (M7 scope):** Uses the **deterministic grounded fallback** (`grounded-fallback`) by default (`AI_PROVIDER_TYPE=none`). External LLM integration (`OpenAiCompatibleLlmClient`) is optional, **not configured by default**, and activates only when all 4 `AI_PROVIDER_*` env vars are supplied together. Intent and prompt-injection matching are keyword/phrase rules.
- **Delay thresholds:** `10` minutes (`PLACED`) and `20` minutes (`ACCEPTED`) are constants in `SupportService`.
- **Single-node local setup:** Production multi-instance deployments should use managed PostgreSQL/Redis, external secrets management, TLS termination, and `SPRING_PROFILES_ACTIVE=prod`.
- **Possible future additions:** OpenAPI/Swagger UI, Postman collection, CI pipeline (`.github/workflows/`), and a semantic/LLM-assisted intent layer with live provider evaluation.

---

## AI Usage Log

- **Development assistance:** I used **ChatGPT** and **Antigravity** to understand code, investigate bugs, and review solutions. All changes were personally verified through code inspection, automated tests, and deployment logs.
- **In-app AI feature (M7):** `POST /api/support/ask` uses the deterministic `grounded-fallback` responder by default (`AI_PROVIDER_TYPE=none`) and answers strictly from verified backend order facts; optional external LLM integration (`OpenAiCompatibleLlmClient`) is not configured by default.

---

## Documentation Index

All detailed module guides are in [learning-docs/](learning-docs/):
- `00_Project_Overview.md` — Project goals, checklist, decisions, roadmap
- `01_Technology_Stack_Explained.md` — Tech stack explained
- `02_System_Architecture.md` — Architecture, Redis structures, failure handling
- `03_Database_Design.md` — Schema & ER design
- `04_API_Documentation.md` — Complete API reference
- `05`–`11` — Deep dives for M1 through M7
- `12_Testing_and_Concurrency.md` — Test matrix, concurrency defense, verified test logs
- `13_Deployment_Guide.md` — Docker Compose, Java 21, Maven Wrapper, production guide
- `14_Interview_Preparation.md` — Pitch, FAQs, trade-offs, demo checklist
- `15_Technical_Glossary.md` — Technical terminology glossary

## Live Deployment

- Frontend (Vercel): https://tomato-food-delivery-2.vercel.app
- Backend (Render): https://tomato-food-delivery-t109.onrender.com
- Backend Health Check: https://tomato-food-delivery-t109.onrender.com/api/health

The frontend communicates with the deployed Spring Boot backend. The health-check endpoint can be used to verify backend availability.

