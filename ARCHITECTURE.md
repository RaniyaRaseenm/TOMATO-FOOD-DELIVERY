# TOMATO — System Architecture

> Adapted from [learning-docs/02_System_Architecture.md](learning-docs/02_System_Architecture.md) and aligned with the implemented codebase (`src/main/java/com/tomato/` and `frontend/`).

---

## 1. High-Level Architecture

TOMATO is a full-stack real-time food delivery platform organized around a **Spring Boot 3.4.5 modular monolith** (Java 21), **PostgreSQL 16** (Flyway `V1`–`V4`), **Redis 7**, and a **React 18 / TypeScript / Vite** frontend packaged for Android via **Capacitor 8**.

```mermaid
flowchart TD
    Clients["Customer, Restaurant, Rider, Admin<br/>React 18 + Vite Web / Capacitor Android"]
    Provider["External Payment Provider<br/>Signed HMAC-SHA256 Webhook"]
    API["Spring Boot 3.4.5 REST and SSE API<br/>Auth · Catalog · Orders · Dispatch · Tracking · Payments · Support"]
    PG["PostgreSQL 16<br/>Persistent Source of Truth, Flyway V1-V4"]
    Redis["Redis 7<br/>GEO · Heartbeat TTL · Streams · Pub/Sub"]
    Worker["In-Process Dispatch and Recovery<br/>@Scheduled + Redis Streams Consumer"]
    SSE["SSE Stream (SseEmitter)<br/>/api/orders/{orderId}/track"]

    Clients -->|"REST (JWT Bearer) + Fetch SSE"| API
    Provider -->|"POST /api/payments/webhook"| API
    API --> PG
    API --> Redis
    PG --> Worker
    Redis --> Worker
    Redis -->|"Pub/Sub order:tracking:*"| SSE
    SSE -->|"Live Rider Position · Status · ETA"| Clients
```

### Why a Modular Monolith?
- One deployable Spring Boot container keeps local development, Docker Compose, and cloud deployment simple with zero inter-service network overhead.
- Each domain module lives in its own package under `com.tomato.*` with clear boundaries, making it straightforward to test, maintain, and split into services later if scale ever requires it.

---

## 2. Technology Stack

| Layer | Technologies |
| --- | --- |
| **Frontend (Web & Android)** | React 18, TypeScript, Vite, Tailwind CSS v4, React Router (`createBrowserRouter`), TanStack Query, Zustand, Leaflet, `@microsoft/fetch-event-source`, Capacitor 8 |
| **Backend API** | Java 21, Spring Boot 3.4.5 (Web, Validation, Data JPA, Data Redis, Security, Actuator), Scheduling |
| **Security** | Stateless HS256 JWT (`jjwt`), BCrypt password hashing, `@PreAuthorize` RBAC, service-level ownership checks (IDOR protection), configurable CORS (`TOMATO_CORS_ALLOWED_ORIGINS`) |
| **Database & Migrations** | PostgreSQL 16, Hibernate (`ddl-auto: validate`), Flyway (`V1__initial_schema.sql` – `V4__payment_uniqueness_guard.sql`) |
| **Real-Time & Caching** | Redis 7 (Lettuce): GEO, ZSET, string TTL heartbeats, Streams, Pub/Sub |
| **Live Tracking Transport** | Server-Sent Events (`SseEmitter`) with authenticated fetch-based streaming (`@microsoft/fetch-event-source`) + JSON snapshot fallback |
| **AI Customer Support** | Deterministic grounded responder (`grounded-fallback`, active by default) + optional OpenAI-compatible HTTP client (`AI_PROVIDER_TYPE`) |
| **Packaging & Containers** | Maven Wrapper (`mvnw` / `mvnw.cmd`), multi-stage `Dockerfile` (non-root user `tomato`), `docker-compose.yml` |

---

## 3. Frontend & API Communication (`frontend/`)

- All API and SSE requests route through a single base URL configured via `VITE_API_BASE_URL`:
  - Local development leaves `VITE_API_BASE_URL` empty and uses the Vite dev proxy (`/api` → `http://localhost:8081`).
  - Deployed web (Vercel) and Android (Capacitor) builds inject an HTTPS backend URL at build time.
- **Role-based routes (`RouteGuards.tsx` / `router.tsx`):**
  - `CUSTOMER`: `/customer`, `/customer/restaurants/:restaurantId`, `/customer/checkout`, `/customer/orders`, `/customer/orders/:orderId`, `/customer/orders/:orderId/track`, `/customer/support`
  - `RESTAURANT`: `/restaurant`
  - `RIDER`: `/rider`
  - `ADMIN`: `/admin` (strictly read-only monitoring console backed only by verified read endpoints)
- **Authentication flow on the client:** JWT is stored in Zustand (`authStore`), attached as `Authorization: Bearer <token>` on API and SSE requests, and cleared automatically on `401` responses or expiry.
- **CORS:** Configured in `SecurityConfig.java` on `/api/**` via `TOMATO_CORS_ALLOWED_ORIGINS` (default: `https://localhost,http://localhost:5173`), allowing `GET, POST, PUT, PATCH, DELETE, OPTIONS` and headers `Authorization, Content-Type, Accept, Idempotency-Key, Cache-Control, Last-Event-ID` (exposing `Idempotency-Replayed`).

---

## 4. Backend Modules (`src/main/java/com/tomato/`)

| Package | Module | Responsibilities |
| --- | --- | --- |
| `config/` | Configuration & Security | `SecurityConfig` (stateless JWT filter chain, CORS, public/admin route rules), `TomatoProperties`, `ProductionSecurityValidator` (`prod` fail-fast secret checks) |
| `common/` | Shared Infrastructure | `GlobalExceptionHandler`, standard `ApiErrorResponse`, custom exceptions, `HealthCheckController` (`GET /api/health` checking live PostgreSQL & Redis) |
| `auth/` | **M1: Authentication & RBAC** | Registration (`ADMIN` self-registration blocked with `403`), login, `GET /api/auth/me`, `GET /api/admin/users`, `AdminBootstrapRunner` (opt-in env-driven admin creation), `JwtService`, `JwtAuthenticationFilter` |
| `restaurant/` | Catalog | Restaurants & menu items CRUD with ownership checks (`assertOwnerOrAdmin`), optional `SampleDataSeeder` (2 demo restaurants & 7 items; disabled by default in `prod`) |
| `order/` | **M2: Order Lifecycle & Idempotency** | Server-side totals, scoped `Idempotency-Key`, state machine (`PLACED → ACCEPTED → READY → PICKED_UP → DELIVERED` + `CANCELLED`), payment-before-accept gate, `order_status_history` audit trail |
| `rider/` | **M3: Rider GPS & Location** | Rider profile (auto-created on `RIDER` signup), online/offline toggle, GPS pings (`POST /api/riders/location`) written to Redis GEO + 60s heartbeat TTL + PostgreSQL snapshot, offline detection scheduler, admin `GET /api/riders/nearby` |
| `dispatch/` | **M4: Automatic Rider Dispatch** | Durable PostgreSQL `dispatch_jobs` & `dispatch_offers`, Redis Streams notification (`dispatch:stream`), 30s offer timeout, expanding search radius, atomic 3-layer accept concurrency defense (`orders → offers → riders` pessimistic locks, conditional SQL updates, partial unique indexes), carrying capacity enforcement |
| `tracking/` | **M5: Real-Time Order Tracking & ETA** | `GET /api/orders/{orderId}/track` (SSE stream) + `/track/snapshot` (JSON), `SseEmitterRegistry` with periodic heartbeats, Redis Pub/Sub fan-out (`order:tracking:{orderId}`), dynamic Haversine ETA (`EtaCalculator`) |
| `payment/` | **M6: Signed Payment Webhooks** | `POST /api/payments/webhook` authenticated via constant-time HMAC-SHA256 over `<timestamp>.<rawBody>` (`±300s` replay window, fail-closed secret), idempotent `webhook_events` + `provider_payment_id` + `V4` single-`SUCCEEDED`-per-order index, read-only `GET /api/orders/{orderId}/payment` *(signed webhook handling only — Razorpay/UPI/card checkout is not implemented)* |
| `support/` | **M7: AI Customer Support** | `POST /api/support/ask` with ownership-first RBAC, privacy-safe `SupportFactsResponse`, prompt-injection filtering, deterministic `GroundedSupportResponder` (`grounded-fallback` active by default when `AI_PROVIDER_TYPE=none`), and optional `OpenAiCompatibleLlmClient` *(not configured by default)* |

---

## 5. End-to-End Request Flow

```mermaid
sequenceDiagram
    participant C as Customer Frontend
    participant P as Payment Provider
    participant R as Restaurant Frontend
    participant API as Spring Boot API
    participant PG as PostgreSQL
    participant RD as Redis
    participant W as Dispatch Worker
    participant D as Rider Frontend
    participant SSE as SSE Stream

    C->>API: POST /api/orders (Idempotency-Key)
    API->>PG: Save order (PLACED, payment=PENDING)
    API-->>C: 201 Created

    P->>API: POST /api/payments/webhook (HMAC-SHA256)
    API->>API: Verify signature and replay window (300s)
    API->>PG: Save unique event and payment=SUCCEEDED
    API-->>P: 200 OK

    R->>API: PATCH /api/orders/{id}/accept
    API->>PG: Verify payment=SUCCEEDED, set ACCEPTED
    API->>RD: Publish tracking update

    R->>API: PATCH /api/orders/{id}/ready
    API->>PG: Set READY and create dispatch_job
    API->>RD: XADD dispatch:stream (orderId)
    API-->>R: 200 OK (returns immediately)

    D->>API: POST /api/riders/location
    API->>RD: GEOADD riders:geo and SET heartbeat (TTL 60s)

    W->>RD: XREADGROUP dispatch:stream
    W->>RD: GEOSEARCH nearest available riders
    W->>PG: Create dispatch_offer (PENDING, 30s expiry)
    D->>API: GET /api/riders/offers
    API-->>D: Pending offer list

    D->>API: POST /api/offers/{offerId}/accept
    API->>PG: Atomic TX (lock order, offer, rider; capacity check)
    API->>RD: Publish tracking update (rider assigned)

    loop Until DELIVERED
        D->>API: POST /api/riders/location
        API->>RD: Update GEO, heartbeat, and publish event
        RD-->>SSE: Forward live coordinates, status, and ETA
        SSE-->>C: Live update pushed (no page refresh)
    end

    D->>API: PATCH /api/orders/{id}/pickup
    API->>PG: Set PICKED_UP
    D->>API: PATCH /api/orders/{id}/deliver
    API->>PG: Set DELIVERED and release rider capacity
    API->>RD: Publish tracking update (DELIVERED)
```

---

## 6. Redis Data Structures

| Redis Key / Channel | Type | Purpose | Lifecycle / TTL |
| --- | --- | --- | --- |
| `riders:geo` | Sorted Set (GEO) | Live `(lng, lat)` coordinates of online riders | Member removed when rider goes offline or silent `>60s` |
| `rider:heartbeat:{riderId}` | String | Last ping timestamp | `60s` TTL (`RIDER_OFFLINE_THRESHOLD_SECONDS`) |
| `riders:last_ping` | Sorted Set | Score = epoch ms of last ping for offline detection scans | Member removed when rider is marked offline |
| `dispatch:stream` | Stream | Best-effort async dispatch trigger (`orderId`, `reason`) | Consumed by group `dispatch-workers`, acked via `XACK` |
| `dispatch:excluded:{orderId}` | Set | Rider IDs already offered/rejected/expired for this order | `24h` TTL |
| `order:tracking:{orderId}` | Pub/Sub Channel | Live JSON events (`location`, `status`, `eta`) | Real-time (ephemeral) |

---

## 7. Authentication & Security Model

- **Stateless JWT:** `JwtAuthenticationFilter` parses `Authorization: Bearer <token>` and populates `TomatoUserDetails` (`userId`, `email`, `fullName`, `ROLE_<role>`). Calling identity is always derived from the signed JWT, never from client-supplied user/rider IDs.
- **Role-based access control:** `SecurityConfig` restricts `/api/admin/**` to `ROLE_ADMIN`; controllers enforce `@PreAuthorize` rules (`CUSTOMER`, `RESTAURANT`, `RIDER`, `ADMIN`).
- **Ownership (IDOR) defense:** Services verify the caller owns the target restaurant, order, dispatch offer, payment record, tracking stream, or support query (unless `ADMIN`).
- **Public endpoints only:** `/api/health`, `/actuator/health/**`, `/actuator/info`, `/api/auth/register`, `/api/auth/login`, and `/api/payments/webhook` (HMAC-SHA256 authenticated).
- **Production guardrails (`SPRING_PROFILES_ACTIVE=prod`):** `ProductionSecurityValidator` fails startup if `JWT_SECRET` or `PAYMENT_WEBHOOK_SECRET` is blank, shorter than 32 bytes, or matches a known development placeholder.

---

## 8. Failure Handling, Concurrency & Key Trade-Offs

| Concern | Design Decision | Why |
| --- | --- | --- |
| **Live tracking** | SSE (`SseEmitter`) + Redis Pub/Sub | Fits one-way server-to-client HTTP streaming naturally and works across multiple backend instances. |
| **High-frequency GPS** | Redis GEO + 60s heartbeat TTL | Avoids hammering PostgreSQL with frequent writes and supports fast radius searches. |
| **Rider goes silent** | Offline scheduler sweeps expired heartbeats | Marks rider `OFFLINE` in PostgreSQL and removes them from `riders:geo` so dispatch avoids stale riders. |
| **Offer ignored (30s)** | `DispatchRecoveryJob` expires overdue `PENDING` offers | Marks expired, excludes the rider, and schedules re-dispatch with expanding radius. |
| **Double-accept race** | Pessimistic row locks + conditional SQL + unique DB indexes | Works safely across multiple instances (unlike in-memory Java locks); losing rider receives `409 Conflict`. |
| **Durable dispatch recovery** | PostgreSQL `dispatch_jobs` as source of truth | Redis Streams accelerates notification; if a stream message is lost or Redis blips, `DispatchRecoveryJob` retries from PostgreSQL. |
| **Payment replay / races** | Raw-byte HMAC + `±300s` window + `webhook_events` + `V4` partial unique index | Forged webhooks fail `401` before DB access; duplicates return `200` (`duplicate: true`); `SUCCEEDED` is never downgraded. |
| **AI hallucination prevention** | Grounded backend facts + deterministic fallback | Answers strictly from verified PostgreSQL/Redis order state; never invents statuses or ETAs. |
| **Known non-implemented items** | No live Razorpay/UPI/card checkout; no global admin list endpoints for riders/payments/dispatch/analytics; external LLM is optional & unconfigured by default | Documented transparently rather than simulated with mock data. |
