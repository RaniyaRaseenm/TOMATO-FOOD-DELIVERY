# 04 — API Documentation

> **Status:** **All mandatory modules M1–M7 (Auth/Admin, Catalog, Orders/State Machine/Idempotency, Rider Location Management, Automatic Rider Dispatch, Real-Time Tracking & ETA, Signed Payment Webhooks, and Grounded AI Customer Support) are implemented and verified live on port `8081`.**

## Conventions

- **Base URL (local verification):** `http://localhost:8081/api` *(container internal port `8080`, mapped to host `8081` by default in `docker-compose.yml`)*
- **Authentication:** Protected endpoints require `Authorization: Bearer <JWT>`.
- **Idempotency:** Write endpoints prone to retries accept `Idempotency-Key: <unique-uuid>` header.
- **Standard Error Shape (`ApiErrorResponse`):**
  ```json
  {
    "timestamp": "2026-12-23T17:10:00Z",
    "status": 409,
    "error": "Conflict",
    "message": "Invalid state transition: PLACED -> DELIVERED",
    "path": "/api/orders/101/deliver"
  }
  ```

---

## 1. M1 — Authentication & Users *(Verified)*

| Method | Endpoint | Allowed Roles | Purpose |
| --- | --- | --- | --- |
| `POST` | `/api/auth/register` | Public | Create account (`CUSTOMER`, `RESTAURANT`, `RIDER`; `ADMIN` self-registration returns `403`). Auto-creates `riders` row for `RIDER`. Returns `201 Created` with `AuthResponse`. |
| `POST` | `/api/auth/login` | Public | Verify BCrypt credentials and return `200 OK` with `{ accessToken, tokenType, expiresInMs, user }`. |
| `GET` | `/api/auth/me` | Any authenticated | Get current logged-in user profile (`UserSummaryResponse`; never returns password hash). |
| `GET` | `/api/admin/users` | `ADMIN` | List all registered accounts (`403` for non-admin roles, `401` when unauthenticated). |

---

## 2. Catalog (Supporting Endpoints — *Verified*)

| Method | Endpoint | Allowed Roles | Purpose |
| --- | --- | --- | --- |
| `GET` | `/api/restaurants` | Any authenticated | List all restaurants ordered by name |
| `GET` | `/api/restaurants/my` | `RESTAURANT`, `ADMIN` | List restaurants owned by the authenticated caller |
| `GET` | `/api/restaurants/{id}` | Any authenticated | Get single restaurant details (`404` if missing, `400` on invalid UUID) |
| `POST` | `/api/restaurants` | `RESTAURANT`, `ADMIN` | Create a restaurant (required `latitude`, `longitude`; owner derived from JWT) |
| `PUT` | `/api/restaurants/{id}` | Owning `RESTAURANT`, `ADMIN` | Update restaurant details (`403` for non-owner `RESTAURANT`) |
| `GET` | `/api/restaurants/{id}/menu` | Any authenticated | List menu items for a restaurant (`404` if restaurant missing) |
| `POST` | `/api/restaurants/{id}/menu` | Owning `RESTAURANT`, `ADMIN` | Add menu item (`403` for non-owner `RESTAURANT`) |
| `PUT` | `/api/restaurants/{id}/menu/{itemId}` | Owning `RESTAURANT`, `ADMIN` | Update menu item scoped to restaurant (`403` non-owner, `404` wrong restaurant) |

---

## 3. M2 — Orders & State Machine *(Verified)*

| Method | Endpoint | Allowed Roles | Purpose |
| --- | --- | --- | --- |
| `POST` | `/api/orders` | `CUSTOMER` | Create order in `PLACED` state with server-calculated totals (`BigDecimal`). Accepts optional `Idempotency-Key` header (scoped per user & endpoint; replays return `201` + `Idempotency-Replayed: true`; payload mismatch returns `409`). |
| `GET` | `/api/orders/{id}` | Owning `CUSTOMER`, owning `RESTAURANT`, assigned `RIDER`, `ADMIN` | Get full order details, item snapshots & status history (`403` for non-owners, `400` on invalid UUID) |
| `GET` | `/api/orders/{id}/history` | Owning `CUSTOMER`, owning `RESTAURANT`, assigned `RIDER`, `ADMIN` | Get chronological status transition audit trail (`order_status_history`) |
| `GET` | `/api/orders/my` | Any authenticated | List orders belonging to the caller (all orders for `ADMIN`) |
| `PATCH` | `/api/orders/{id}/accept` | Owning `RESTAURANT`, `ADMIN` | `PLACED -> ACCEPTED` (requires `payment_status == SUCCEEDED` when `ORDER_REQUIRE_PAYMENT_BEFORE_ACCEPT=true`, else `409`) |
| `PATCH` | `/api/orders/{id}/ready` | Owning `RESTAURANT`, `ADMIN` | `ACCEPTED -> READY` (publishes `OrderStatusChangedEvent` seam for M4/M5) |
| `PATCH` | `/api/orders/{id}/pickup` | Assigned `RIDER`, `ADMIN` | `READY -> PICKED_UP` (`403` for unassigned or different rider) |
| `PATCH` | `/api/orders/{id}/deliver` | Assigned `RIDER`, `ADMIN` | `PICKED_UP -> DELIVERED` (terminal state; future transitions return `409`) |
| `PATCH` | `/api/orders/{id}/cancel` | `PLACED`: owning `CUSTOMER`/owning `RESTAURANT`/`ADMIN`; `ACCEPTED`/`READY`: owning `RESTAURANT`/`ADMIN` | Cancel order with optional `{ "reason": "..." }`. `PICKED_UP`/`DELIVERED`/`CANCELLED` return `409`; `CUSTOMER` cancelling `ACCEPTED`/`READY` returns `403`. |

---

## 4. M3 — Rider Location Management *(Verified)*

| Method | Endpoint | Allowed Roles | Purpose |
| --- | --- | --- | --- |
| `POST` | `/api/riders/location` | `RIDER` (own profile only!) | Send GPS ping (`latitude`, `longitude`) every 5s; validates finite bounds (`400` on out-of-range/`NaN`/`Infinity`); writes PostgreSQL then Redis GEO/ZSET/60s heartbeat (`503` rolls back DB). |
| `PATCH` | `/api/riders/availability` | `RIDER` (own profile only!) | Toggle online/offline intention (`{ "online": true/false }`); preserves `BUSY` when at capacity; going offline removes rider from Redis. |
| `GET` | `/api/riders/me` | `RIDER` | View own status, active count, capacity, last ping, and `heartbeatAlive` (`null` if Redis unavailable). |
| `GET` | `/api/riders/nearby` | `ADMIN` | Query nearest riders (`latitude`, `longitude`, optional `radiusKm=5.0`, `limit=10`, `availableOnly=true`). Over-fetches Redis GEO and cross-checks live heartbeat & PostgreSQL capacity. |

*Security note (PDF p. 4):* A `CUSTOMER` calling `POST /api/riders/location` receives `403 Forbidden`, `RIDER` calling `/nearby` receives `403`, and `ADMIN` calling `/location` or `/me` receives `403`. Endpoints always resolve the rider ID from the JWT user ID rather than trusting a `riderId` from the request body.

---

## 5. M4 — Automatic Dispatch & Offers *(Verified)*

| Method | Endpoint | Allowed Roles | Purpose |
| --- | --- | --- | --- |
| `GET` | `/api/riders/offers` | `RIDER` (own offers only!) | List offers for the authenticated rider (optional `?status=PENDING`) |
| `GET` | `/api/offers/{offerId}` | Target `RIDER` only, or `ADMIN` | Get single offer (`403` if another rider tries to access it; `404` if missing) |
| `POST` | `/api/offers/{offerId}/accept` | Target `RIDER` only | Atomically accept offer within 30s & capacity (`200` winner, `403` wrong rider/role, `409` expired/taken/full/ineligible) |
| `POST` | `/api/offers/{offerId}/reject` | Target `RIDER` only | Reject offer -> excludes rider & triggers immediate re-dispatch to next nearest eligible rider |
| `GET` | `/api/orders/{id}/dispatch-offers` | `ADMIN`, owning `RESTAURANT` | Audit summary: `assignedRiderId`, durable `dispatchJob` state, and chronological `offers` list (`403` for non-owners/customers/riders) |

---

## 6. M5 — Real-Time Tracking & ETA *(Verified — Mandatory PDF Endpoint)*

| Method | Endpoint | Allowed Roles | Purpose |
| --- | --- | --- | --- |
| `GET` | `/api/orders/{id}/track` | Owning `CUSTOMER`, `ADMIN` | **Mandatory PDF endpoint.** SSE stream (`text/event-stream`) emitting `tracking-snapshot`, `order-status-updated`, `location-updated`, `eta-updated`, and `tracking-unavailable` with rider lat/lng, status, and ETA. Closes cleanly on `DELIVERED`/`CANCELLED`. |
| `GET` | `/api/orders/{id}/track/snapshot` | Owning `CUSTOMER`, `ADMIN` | Companion one-shot JSON snapshot returning the latest authoritative `TrackingSnapshotResponse`. |

*Error & security note:* Unauthenticated requests return `401` JSON, wrong customer / `RESTAURANT` / `RIDER` return `403` JSON, and unknown orders return `404` JSON — even when the caller sends `Accept: text/event-stream`.

---

## 7. M6 — Payment Webhook *(Verified)*

| Method | Endpoint | Auth Mechanism | Purpose |
| --- | --- | --- | --- |
| `POST` | `/api/payments/webhook` | **HMAC-SHA256 signature headers** (no JWT — called by payment provider) | Constant-time raw-body HMAC verification, `±300s` replay window, fail-closed secret, idempotent `200 OK` on duplicate `event_id`, records payment once, unlocks `PLACED -> ACCEPTED`. |
| `GET` | `/api/orders/{id}/payment` | Owning `CUSTOMER`, owning `RESTAURANT`, `ADMIN` | View `orderPaymentStatus` and verified payment records (never exposes card details or secrets). |

Verified webhook security headers:
- `X-Webhook-Signature`: Lowercase 64-char hex HMAC-SHA256 of `<timestamp>.<exactRawBody>`
- `X-Webhook-Timestamp`: Unix epoch seconds (must be within `±300s`, configurable via `PAYMENT_WEBHOOK_MAX_AGE_SECONDS`)
- `X-Webhook-Event-Id`: Unique event ID (claimed atomically in `webhook_events.event_id`; forged events never inserted)

---

## 8. M7 — AI Customer Support *(Verified — Mandatory PDF Endpoint)*

| Method | Endpoint | Allowed Roles | Purpose |
| --- | --- | --- | --- |
| `POST` | `/api/support/ask` | Owning `CUSTOMER`, `ADMIN` | **Mandatory PDF endpoint.** Accepts `{ "orderId": "<uuid>", "question": "<max 500 chars>" }`, returns `{ answer, grounded, responseMode, questionIntent, facts }` strictly grounded in live PostgreSQL/Redis state. Never invents status or ETA; degrades cleanly to `grounded-fallback` if tracking/Redis or optional LLM is unavailable. |

*Error & security note:* Unauthenticated requests return `401`; `RESTAURANT`, `RIDER`, or non-owning `CUSTOMER` return `403`; unknown `orderId` returns `404`; missing `orderId`, blank/`>500`-char `question`, or malformed JSON return `400`. Prompt-injection/cross-order queries skip the LLM and return a safe `grounded-fallback` response without loading other orders or exposing secrets.

---

## 9. Health / Admin Monitoring

| Method | Endpoint | Allowed Roles | Purpose |
| --- | --- | --- | --- |
| `GET` | `/actuator/health` | Public | Container & DB/Redis health check |

