# 02 — System Architecture

> **Status:** **Implemented Architecture (M1–M7)** — reflects the working modular monolith under `src/main/java/com/tomato/` and verified PostgreSQL/Redis setup.

---

## 1. Architecture from the Assignment PDF (p. 2)

The official PDF architecture diagram flows top-to-bottom like this:

```mermaid
flowchart TD
    Clients["Customer / Restaurant / Rider\n(API requests and location updates)"]
    API["Spring Boot REST API\n(Authentication · Orders · Payments · Validation)"]
    PG["PostgreSQL\n(Persistent data)"]
    Redis["Redis\n(Queue · GEO · Cache)"]
    Worker["Async Dispatch Worker\n(Rider assignment)"]
    RT["WebSocket / SSE\n(Live tracking)"]
    Live["Customer receives live order updates\n(Rider position · Order status · ETA)"]

    Clients --> API
    API --> PG
    API --> Redis
    PG --> Worker
    Redis --> Worker
    Redis --> RT
    Worker --> Live
    RT --> Live
```

*(Note: A Payment Provider also calls the Spring Boot REST API via a signed webhook — M6 — and Customer Support calls `POST /api/support/ask` — M7.)*

---

## 2. How Every Layer Fits Together

We will organize the Spring Boot backend as a clean **modular monolith** (one deployable app, clearly separated packages for each module). Why a modular monolith instead of microservices?
- The PDF architecture shows **one Spring Boot REST API** with PostgreSQL, Redis, an Async Dispatch Worker, and SSE/WebSocket.
- For a beginner and a hiring challenge, microservices add massive deployment/network overhead with zero benefit here.
- Keeping modules cleanly separated in packages makes it easy to understand, test, and explain in an interview (and split into services later if scale ever demanded it).

### Proposed End-to-End Flow (Happy Path)

```mermaid
sequenceDiagram
    participant C as Customer
    participant P as Payment Provider
    participant R as Restaurant
    participant API as Spring Boot API
    participant PG as PostgreSQL
    participant RD as Redis (GEO + Streams + Pub/Sub)
    participant W as Async Dispatch Worker
    participant D as Rider
    participant SSE as SSE Stream (GET /orders/{id}/track)

    C->>API: POST /api/orders (Idempotency-Key)
    API->>PG: Save order (PLACED, payment=PENDING)
    API-->>C: 201 Created

    P->>API: POST /api/payments/webhook (HMAC-SHA256 signed)
    API->>API: Verify signature + replay window
    API->>PG: Save unique event & payment=SUCCEEDED
    API-->>P: 200 OK

    R->>API: PATCH /api/orders/{id}/accept
    API->>PG: Check payment=SUCCEEDED -> ACCEPTED
    API->>RD: Publish tracking update

    R->>API: PATCH /api/orders/{id}/ready
    API->>PG: ACCEPTED -> READY
    API->>RD: XADD dispatch:stream (orderId)
    API-->>R: 200 OK (returns immediately!)

    D->>API: POST /api/riders/location (every 5s)
    API->>RD: GEOADD riders:geo + SET heartbeat TTL=60s

    W->>RD: XREADGROUP dispatch:stream
    W->>RD: GEOSEARCH nearest available riders
    W->>PG: Create dispatch_offer (PENDING, expires in 30s)
    W-->>D: Offer visible via GET /api/riders/offers

    D->>API: POST /api/offers/{offerId}/accept
    API->>PG: Atomic TX: lock order/rider, verify capacity, ACCEPTED
    API->>RD: Publish tracking update (rider assigned)

    loop Every 5s until DELIVERED
        D->>API: POST /api/riders/location
        API->>RD: Update GEO + heartbeat + publish tracking event
        RD-->>SSE: Forward live lat/lng + status + ETA
        SSE-->>C: Live update pushed (no page refresh)
    end
```

---

## 3. Package Structure (Implemented)

Clean modular monolith layout under `src/main/java/com/tomato/`:

- `config/` — Spring Security, Redis, Jackson, Scheduling, OpenAPI (optional)
- `common/` — Global exception handler, standard error DTOs, geo/ETA math helpers
- `auth/` *(M1)* — Registration, login, JWT filter & token provider, user entity
- `restaurant/` — Restaurants & menu items (lightweight catalog for orders)
- `order/` *(M2)* — Order lifecycle, state machine validator, idempotency service, audit history
- `rider/` *(M3)* — Rider profile, 5s location ping API, Redis GEO repository, 60s offline scheduler
- `dispatch/` *(M4)* — Redis Stream producer/consumer, offer manager, 30s timeout scheduler, atomic accept
- `tracking/` *(M5)* — SSE emitter registry, Redis Pub/Sub subscriber, ETA calculator, `GET /api/orders/{id}/track`
- `payment/` *(M6)* — HMAC-SHA256 verifier, replay guard, webhook controller, payment ledger
- `support/` *(M7)* — `POST /api/support/ask`, grounded backend context builder, AI client + fallback

---

## 4. Key Architectural Decisions & Trade-Offs (Preview)

| Decision | Chosen Option (Proposed) | Alternative | Why Chosen |
| --- | --- | --- | --- |
| Live tracking protocol | **SSE (`SseEmitter`)** | WebSocket | Matches `GET /api/orders/:id/track` naturally; one-way server-to-client push is simpler and HTTP-friendly. |
| Hot rider coordinates | **Redis GEO + TTL** | PostgreSQL every 5s | Avoids heavy disk writes (100–200+ writes/sec) and makes radius search very fast. |
| Dispatch decoupling | **Redis Streams** | Synchronous call or Thread.sleep | Required by PDF; restaurant API returns immediately while dispatch retries safely in background. |
| Double-accept prevention | **PostgreSQL TX + conditional update + locking + partial unique index** | Java `synchronized` only | Java `synchronized` breaks when running 2+ server instances; DB locks work across all instances! |
| Multi-instance live updates | **Redis Pub/Sub + SSE** | In-memory list only | Allows any server instance receiving a rider ping to reach the customer connected to a different instance. |
| AI grounding | **Backend context retrieval + strict prompt (+ fallback)** | Letting LLM guess | PDF explicitly forbids inventing order status or ETA. |

---

## 5. Redis Data Structures (Implemented)

| Redis Key Pattern | Type | Purpose | TTL / Lifecycle |
| --- | --- | --- | --- |
| `riders:geo` | Sorted Set (GEO) | Live `(lng, lat)` of **online** riders | Members removed when rider goes offline / silent >60s |
| `rider:heartbeat:{riderId}` | String | Value = last ping timestamp | **60s TTL** — expires if rider stops pinging |
| `riders:last_ping` | Sorted Set | Score = epoch ms of last ping (fast range scan for offline cleanup job) | Removed when marked offline |
| `dispatch:stream` | Stream | Async dispatch jobs (`orderId`, `triggerReason`) | Consumed by group `dispatch-workers`, acked via `XACK` |
| `dispatch:excluded:{orderId}` | Set | Rider IDs already offered / rejected / expired for this order | TTL e.g. 2 hours |
| `order:tracking:{orderId}` | Pub/Sub Channel | Live JSON events (`position`, `status`, `eta`) | Real-time (fire-and-forget) |
| `order:cache:{orderId}` | String (JSON) *(optional)* | Short-lived snapshot of latest order tracking payload | e.g., 30s TTL, invalidated on status change |

---

## 6. How We Handle Failures & Scale (50,000 Orders/Day)

- **Rider goes silent (network drop):** Heartbeat expires after 60s -> scheduled job marks rider `OFFLINE` in PostgreSQL and removes them from `riders:geo` so dispatch won't pick a dead rider.
- **Rider ignores offer for 30s:** Scheduled timeout job atomically expires `PENDING` offers where `expires_at <= now()`, adds rider to `dispatch:excluded:{orderId}`, and pushes a re-dispatch message to `dispatch:stream`.
- **Two riders accept at the same millisecond:** PostgreSQL enforces atomicity so only 1 wins; the loser receives `409 Conflict` with a clear message.
- **Server restarts mid-dispatch:** Because offers and order status live in PostgreSQL and jobs live in Redis Streams (with consumer groups + `XACK`), unacknowledged/expired work can be recovered.
- **Horizontal scaling:** Stateless JWT + PostgreSQL locks + Redis GEO/Streams/Pub/Sub mean we can run multiple Spring Boot instances behind a load balancer without breaking concurrency or live tracking.

