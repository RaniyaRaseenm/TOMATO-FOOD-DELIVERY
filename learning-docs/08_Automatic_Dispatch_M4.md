# 08 — Module M4: Automatic Rider Dispatch

> **Status:** **Implemented and Verified** — Maven build (`BUILD SUCCESS`), **`122/122`** tests passed (`100` existing M1/M2/M3 + `22` new M4 incl. real PostgreSQL + Redis multi-threaded concurrency tests), Flyway **`V3`** applied (`1:true, 2:true, 3:true`), and **`33/33`** live HTTP/Stream/DB/Redis assertions passed on port `8081`.
> **PDF Priority:** **Critical — "Most important engineering challenge"** | **Estimated Marks Category:** `Dispatch` (**20 marks — highest single category!**)

---

## 1. Purpose

Automatically find the nearest eligible rider whenever an order becomes `READY`, offer the order asynchronously, give the rider **30 seconds** to accept, move to the next nearest eligible rider if rejected or expired, and guarantee two strict invariants:

1. **No double-assignment:** If multiple requests attempt to accept the same order simultaneously, **only one wins**.
2. **No overloading:** A rider can **never** exceed their configured `max_capacity` (default `2`).

---

## 2. How Dispatch Works Step by Step

```mermaid
sequenceDiagram
    participant R as Restaurant
    participant OrderSvc as OrderService (M2)
    participant Listener as DispatchOrderEventListener
    participant PG as PostgreSQL
    participant Stream as Redis Stream (dispatch:stream)
    participant Worker as DispatchRecoveryJob / DispatchEngine
    participant Geo as Redis GEO (M3)
    participant Rider as Rider App

    R->>OrderSvc: PATCH /api/orders/{id}/ready
    OrderSvc->>PG: ACCEPTED -> READY
    OrderSvc->>Listener: OrderStatusChangedEvent (READY)
    Listener->>PG: Create durable dispatch_jobs row (PENDING)
    Note over Listener,Stream: AFTER_COMMIT (best-effort)
    Listener->>Stream: XADD dispatch:stream { orderId }
    OrderSvc-->>R: 200 OK (non-blocking!)

    Worker->>Stream: XREADGROUP dispatch-workers (every 1s)
    Worker->>PG: Lock order + job; verify READY, unassigned, paid
    Worker->>Geo: GEOSEARCH riders:geo near restaurant
    Worker->>PG: Single batch load candidates; skip excluded/offline/busy/stale/full
    Worker->>PG: Lock selected rider; INSERT dispatch_offers (PENDING, +30s)
    Worker->>Stream: XACK message

    alt Rider accepts within 30s
        Rider->>PG: POST /api/offers/{id}/accept (3-layer atomic TX)
        PG-->>Rider: 200 OK (winner) OR 409 Conflict (loser/expired/full)
    else Rider rejects
        Rider->>PG: POST /api/offers/{id}/reject
        PG->>Stream: Mirror excluded set + XADD dispatch:stream
    else 30s Timeout expires
        Worker->>PG: Sweep finds expires_at <= now() -> EXPIRED
        PG->>Stream: Mirror excluded set + XADD dispatch:stream
    end
```

*(If Redis is down or the app restarts, `DispatchRecoveryJob` automatically picks up due `dispatch_jobs` rows from PostgreSQL every `2s` — zero lost orders!)*

### Recovery Architecture & Redis Dependency Boundary

- **Durable source of truth (PostgreSQL):** `dispatch_jobs` (one row per order via `order_id UNIQUE`, indexed by `idx_dispatch_jobs_due` on `PENDING` / `WAITING_FOR_RIDER`) and `dispatch_offers` (including authoritative rider exclusions via `EXCLUDED_STATUSES`) are the sole durable source of truth for dispatch state.
- **Best-effort notification channel (Redis Streams):** `dispatch:stream` (consumer group `dispatch-workers`) is only a low-latency wakeup trigger published `AFTER_COMMIT` (`DispatchOrderEventListener`, `DispatchOfferService`). Failures when publishing, reading, or acknowledging stream messages are logged and contained so dispatch work is never lost.
- **PostgreSQL recovery sweeps:** `DispatchRecoveryJob.runRecoverySweep()` runs every `recovery-interval-ms` (default `2000ms`) to call `expireOverdueOffers()` and `dispatchDueJobs()`. If a Redis Stream message is lost, fails to publish, or stays unacknowledged after an exception in `pollStream()`, PostgreSQL retries every due `PENDING` / `WAITING_FOR_RIDER` job automatically.
- **No Redis PEL reclaim required:** `DispatchStreamService.readPendingMessages()` uses `ReadOffset.lastConsumed()` (`>`) to consume new unread entries only; PEL reclaim via `XAUTOCLAIM` or `XCLAIM` is intentionally **not** required for correctness because PostgreSQL recovery owns retries and durability. (Unacknowledged entries left in the PEL do not cause lost orders, though stream trimming or best-effort acking can be considered later for Redis memory hygiene.)
- **Concurrency & idempotency protection (PostgreSQL):** Duplicate triggers or retries cannot create duplicate offers or double-assignments because `DispatchEngine.attemptDispatch()` and `DispatchOfferService.acceptOffer()` enforce canonical `PESSIMISTIC_WRITE` locking (`orders -> dispatch_jobs` / `orders -> dispatch_offers -> riders`), atomic conditional SQL updates (`rowsUpdated == 1`), and partial unique/check constraints (`ux_dispatch_offers_one_pending_per_order`, `ux_dispatch_offers_one_accepted_per_order`, `ux_dispatch_offers_order_rider_pending`, `chk_rider_capacity`).
- **Redis GEO dependency remains:** While PostgreSQL recovery replaces Redis Streams for durable retries, rider proximity lookup still depends on Redis GEO (`RiderLocationRedisRepository.findNearby`). During a Redis GEO outage, `DispatchEngine` marks the job `WAITING_FOR_RIDER` with `REDIS_UNAVAILABLE` backoff until Redis is reachable again; PostgreSQL cannot replace that geospatial lookup.

---

## 3. Solving the Double-Accept & Capacity Race Conditions (3 Layers of Defense!)

Inside `DispatchOfferService.acceptOffer(...)`:
1. **Empty Hibernate L1 cache before locking:** Scalar UUID projections (`RiderRepository.findIdByUserId`, `DispatchOfferRepository.findOfferTargetById`) verify ownership **without** caching stale `@Version` entities before acquiring locks.
2. **Canonical pessimistic lock order (`PESSIMISTIC_WRITE`):** Always locks **`orders` -> `dispatch_offers` -> `riders`** (same `orders -> riders` order used by `OrderService.markDelivered` and `cancelOrder`), making deadlocks mathematically impossible.
3. **Atomic conditional SQL updates (all 3 must return `1` row updated, else `409 Conflict` rolls back everything):**
   - `DispatchOfferRepository.acceptIfPendingAndNotExpired`: `WHERE status = 'PENDING' AND expires_at > :now AND rider_id = :riderId`
   - `OrderRepository.assignRiderIfReadyAndUnassigned`: `WHERE status = 'READY' AND assigned_rider_id IS NULL`
   - `RiderRepository.incrementActiveOrdersIfAvailable`: `WHERE is_online = TRUE AND availability_status = 'AVAILABLE' AND active_order_count < max_capacity` (flips `availability_status` to `'BUSY'` atomically when `active_order_count + 1 >= max_capacity`).
4. **PostgreSQL schema safety nets (last line of defense):**
   - `ux_dispatch_offers_one_accepted_per_order` (`WHERE status = 'ACCEPTED'`)
   - `ux_dispatch_offers_one_pending_per_order` (`WHERE status = 'PENDING'`, added in `V3`)
   - `ux_dispatch_offers_order_rider_pending` (`WHERE status = 'PENDING'`)
   - `CHECK (active_order_count <= max_capacity)` on `riders`

---

## 4. Files and Classes Involved

- **Migration:** `src/main/resources/db/migration/V3__dispatch_tracking.sql`
- **Entities & Enums:** `DispatchOffer.java`, `DispatchOfferStatus.java`, `DispatchJob.java`, `DispatchJobStatus.java`
- **Repositories:** `DispatchOfferRepository.java`, `DispatchJobRepository.java`, plus lock/atomic methods added to `OrderRepository.java` and `RiderRepository.java`
- **Core Services & Listeners:**
  - `DispatchStreamService.java` — Redis Stream producer/consumer (`dispatch:stream`, group `dispatch-workers`) + excluded-rider mirror (`dispatch:excluded:{orderId}`)
  - `DispatchEngine.java` — Payment gate, Redis GEO search, single batch PostgreSQL eligibility check, lock fall-through, radius expansion & retry backoff
  - `DispatchOfferService.java` — Ownership-protected offer listing/details, 3-layer atomic accept, reject + immediate re-dispatch, per-offer expiry, order dispatch summary
  - `DispatchOrderEventListener.java` — Decoupled `@EventListener` (durable job creation on `READY`, cancel cleanup on `CANCELLED`) + `AFTER_COMMIT` Redis Stream publish
  - `DispatchRecoveryJob.java` — Initializes consumer group on boot, polls `dispatch:stream`, expires overdue offers, retries due `dispatch_jobs`
- **Controller & DTOs:** `DispatchController.java`, `DispatchOfferResponse.java`, `DispatchJobResponse.java`, `OrderDispatchSummaryResponse.java`
- **Capacity Hooks:** `Rider.decrementActiveOrderCount()`, `OrderService.markDelivered`, `OrderService.cancelOrder` (lock `orders -> riders` and release slot; offline riders stay `OFFLINE`)

---

## 5. Configuration Properties (`application.yml` / `.env.example`)

| Property | Default | Purpose |
| --- | --- | --- |
| `tomato.dispatch.offer-timeout-seconds` | `30` | Offer response deadline |
| `tomato.dispatch.initial-radius-km` | `5.0` | Starting GEO search radius |
| `tomato.dispatch.radius-step-km` | `5.0` | Radius increment when no rider found |
| `tomato.dispatch.max-radius-km` | `20.0` | Maximum expanded radius |
| `tomato.dispatch.geo-candidate-limit` | `50` | Max GEO results fetched per sweep |
| `tomato.dispatch.retry-backoff-seconds` | `10` | Base retry backoff |
| `tomato.dispatch.max-retry-backoff-seconds` | `60` | Capped retry backoff |
| `tomato.dispatch.recovery-interval-ms` | `2000` | Expiry & durable job recovery cadence |
| `tomato.dispatch.stream-poll-interval-ms` | `1000` | Redis Stream polling cadence |
| `tomato.dispatch.stream-enabled` | `true` | Toggle Redis Stream fast-path |

---

## 6. API Request and Response Examples

### `GET /api/riders/offers?status=PENDING` (`RIDER` only)
```json
[
  {
    "offerId": "a1b2...",
    "orderId": "c3d4...",
    "riderId": "e5f6...",
    "restaurantId": "7890...",
    "restaurantName": "M4 ABC Restaurant",
    "distanceKm": 0.528,
    "status": "PENDING",
    "offeredAt": "2026-12-24T04:10:15Z",
    "expiresAt": "2026-12-24T04:10:45Z",
    "respondedAt": null
  }
]
```
*(No private customer email/address/personal data is exposed in rider offer responses.)*

### `POST /api/offers/{offerId}/accept` (`RIDER` target only)
- Winner: **`200 OK`** with `"status": "ACCEPTED"` and `"respondedAt"` set.
- Duplicate/expired/already assigned/full: **`409 Conflict`**.
- Another rider: **`403 Forbidden`**.

### `POST /api/offers/{offerId}/reject` (`RIDER` target only)
- **`200 OK`** with `"status": "REJECTED"`; rider is excluded from future offers on this order and re-dispatch runs immediately.

### `GET /api/orders/{id}/dispatch-offers` (owning `RESTAURANT` or `ADMIN`)
```json
{
  "orderId": "c3d4...",
  "orderStatus": "READY",
  "assignedRiderId": "99aa...",
  "dispatchJob": {
    "jobId": "...",
    "orderId": "c3d4...",
    "status": "ASSIGNED",
    "attemptCount": 2,
    "currentRadiusKm": 5.0,
    "lastError": null,
    "nextAttemptAt": "...",
    "createdAt": "...",
    "updatedAt": "..."
  },
  "offers": [
    { "status": "REJECTED", "...": "..." },
    { "status": "ACCEPTED", "...": "..." }
  ]
}
```

---

## 7. Database Tables & Redis Keys

- **PostgreSQL:** `orders` (`assigned_rider_id`), `riders` (`active_order_count`, `max_capacity`, `availability_status`), `order_status_history`, `dispatch_offers`, **`dispatch_jobs` (new in `V3`)**
- **Redis:** `dispatch:stream` (consumer group `dispatch-workers`), `dispatch:excluded:{orderId}` (24h TTL mirror), plus M3's `riders:geo`, `riders:last_ping`, `rider:heartbeat:{riderId}`

---

## 8. Key Engineering Decisions & Edge Cases

- **PostgreSQL `dispatch_jobs` alongside Redis Streams:** Redis Streams is a best-effort, low-latency trigger; PostgreSQL (`dispatch_jobs` + `dispatch_offers`) is the durable source of truth and drives retries even if stream messages are lost or left unacknowledged. PEL reclaim (`XAUTOCLAIM`/`XCLAIM`) is intentionally not required. Redis GEO is still required for rider proximity lookup (`REDIS_UNAVAILABLE` backs off in `dispatch_jobs` until Redis returns).
- **No `Thread.sleep(30_000)`:** Deadlines live in `dispatch_offers.expires_at`; SQL checks `expires_at > :now` on accept so an expired offer fails with `409` even before the scheduler runs.
- **No N+1 queries:** `DispatchEngine` loads all GEO candidate riders in one `findAllById(...)` query, and `DispatchOfferService` batch-loads orders and restaurants.
- **Fall-through on mid-sweep race:** If the closest eligible rider becomes unavailable right before `findByIdForUpdate`, `DispatchEngine` immediately continues checking the next eligible candidate.
- **No re-offering rejected/expired riders:** Authoritative exclusion query reads PostgreSQL `dispatch_offers` for `status IN ('PENDING', 'ACCEPTED', 'REJECTED', 'EXPIRED')`.
- **Unpaid orders never dispatched:** `DispatchEngine` and `DispatchOfferService.acceptOffer` both re-check `payment_status == SUCCEEDED` when `ORDER_REQUIRE_PAYMENT_BEFORE_ACCEPT=true`.
- **Cancellation safety:** Cancelling a `READY` order cancels all `PENDING` offers and marks `dispatch_jobs` `CANCELLED` in the same transaction.
- **Capacity release safety:** `DELIVERED` and `CANCELLED` decrement `active_order_count` (never below `0`); offline riders stay `OFFLINE` instead of being flipped to `AVAILABLE`.

---

## 9. Tests and Live Verification Results

- **Maven build:** `mvn -o -B clean package` (JDK `21.0.13.1`, Maven `C:\tools\apache-maven\bin\mvn.cmd`) -> **`BUILD SUCCESS`** (`43.936 s`)
- **Total automated tests:** **`122/122` passed** (`0` failures, `0` errors, `0` skipped) — `100` existing M1/M2/M3 + `22` new M4:
  - `DispatchConcurrencyIntegrationTest`: **`6/6`** *(real PostgreSQL + Redis, `CountDownLatch` multi-threaded races)*
  - `DispatchEngineTest`: **`5/5`**
  - `DispatchOfferServiceTest`: **`5/5`**
  - `DispatchOrderEventListenerTest`: **`3/3`**
  - `DispatchSecurityWebMvcTest`: **`3/3`**
- **Live HTTP/DB/Redis verification (port `8081`, Redis Streams ON):** **`33/33` assertions passed**, including Flyway `1:true,2:true,3:true`, RBAC `401`/`403`, payment gate `409`, async skip-busy selection (PDF Rider A/B/C), rejection fallback, **5 concurrent HTTP accepts returning `1×200` + `4×409`**, capacity increment & release on `DELIVERED`, 30s expiry fallback, and order cancellation cleanup.
- **Known limitation:** `DispatchStreamService` logs a harmless unchecked-cast compiler note; M4 live verification simulates payment confirmation via SQL because M6 (Payment Webhooks) is not implemented yet.
