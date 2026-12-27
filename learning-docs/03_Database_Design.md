# 03 — Database Design (PostgreSQL)

> **Status:** **Verified Live in PostgreSQL `16.16` (Schema Version `v4`)** — Flyway applied [V1__initial_schema.sql](file:///c:/TOMATO-FOOD-DELIVERY/src/main/resources/db/migration/V1__initial_schema.sql), [V2__scope_idempotency_key_uniqueness.sql](file:///c:/TOMATO-FOOD-DELIVERY/src/main/resources/db/migration/V2__scope_idempotency_key_uniqueness.sql), [V3__dispatch_tracking.sql](file:///c:/TOMATO-FOOD-DELIVERY/src/main/resources/db/migration/V3__dispatch_tracking.sql), and [V4__payment_uniqueness_guard.sql](file:///c:/TOMATO-FOOD-DELIVERY/src/main/resources/db/migration/V4__payment_uniqueness_guard.sql) (`flyway_schema_history`: `1:true, 2:true, 3:true, 4:true`). All **11 JPA entities** (`users`, `restaurants`, `menu_items`, `riders`, `orders`, `order_items`, `order_status_history`, `dispatch_offers`, `dispatch_jobs`, `payments`, `webhook_events`) pass Hibernate `ddl-auto: validate`, and `idempotency_keys` uses `JdbcTemplate`. **M5** reads existing tables + Redis Pub/Sub (`order:tracking:<orderId>`).

---

## 1. Entity-Relationship (ER) Diagram

```mermaid
erDiagram
    USERS ||--o{ RESTAURANTS : owns
    USERS ||--o| RIDERS : "has profile"
    USERS ||--o{ ORDERS : "places (customer)"
    RESTAURANTS ||--o{ MENU_ITEMS : serves
    RESTAURANTS ||--o{ ORDERS : receives
    RIDERS ||--o{ ORDERS : "delivers (assigned)"
    ORDERS ||--|{ ORDER_ITEMS : contains
    MENU_ITEMS ||--o{ ORDER_ITEMS : referenced_by
    ORDERS ||--o{ ORDER_STATUS_HISTORY : tracks
    ORDERS ||--o{ DISPATCH_OFFERS : generates
    RIDERS ||--o{ DISPATCH_OFFERS : receives
    ORDERS ||--o{ PAYMENTS : paid_by
    USERS ||--o{ IDEMPOTENCY_KEYS : creates

    USERS {
        uuid id PK
        varchar email UK
        varchar password_hash
        varchar full_name
        varchar role
        timestamptz created_at
    }

    RESTAURANTS {
        uuid id PK
        uuid owner_user_id FK
        varchar name
        double latitude
        double longitude
        boolean is_open
    }

    RIDERS {
        uuid id PK
        uuid user_id FK
        boolean is_online
        varchar availability_status
        int active_order_count
        int max_capacity
        double last_lat
        double last_lng
        timestamptz last_ping_at
        bigint version
    }

    ORDERS {
        uuid id PK
        uuid customer_id FK
        uuid restaurant_id FK
        uuid assigned_rider_id FK
        varchar status
        varchar payment_status
        double delivery_lat
        double delivery_lng
        numeric total_amount
        int estimated_eta_minutes
        timestamptz estimated_delivery_at
        bigint version
        timestamptz created_at
        timestamptz updated_at
    }

    DISPATCH_OFFERS {
        uuid id PK
        uuid order_id FK
        uuid rider_id FK
        double distance_km
        varchar status
        timestamptz offered_at
        timestamptz expires_at
        timestamptz responded_at
        bigint version
    }

    ORDER_STATUS_HISTORY {
        uuid id PK
        uuid order_id FK
        varchar from_status
        varchar to_status
        uuid changed_by_user_id FK
        varchar changed_by_role
        text reason
        timestamptz created_at
    }

    PAYMENTS {
        uuid id PK
        uuid order_id FK
        varchar provider_payment_id UK
        numeric amount
        varchar currency
        varchar status
        timestamptz paid_at
    }

    WEBHOOK_EVENTS {
        uuid id PK
        varchar event_id UK
        varchar event_type
        timestamptz payload_timestamp
        boolean signature_valid
        varchar status
        timestamptz processed_at
    }

    IDEMPOTENCY_KEYS {
        uuid id PK
        varchar idempotency_key UK
        uuid user_id FK
        varchar endpoint
        varchar request_hash
        int response_status
        jsonb response_body
        timestamptz expires_at
    }
```

---

## 2. Table-by-Table Purpose & Key Constraints

### 2.1 `users` (M1)
Stores login accounts for all 4 roles.
- `email`: `UNIQUE NOT NULL`
- `password_hash`: bcrypt-hashed password (**never** store plain text!)
- `role`: `CHECK (role IN ('CUSTOMER', 'RESTAURANT', 'RIDER', 'ADMIN'))`

### 2.2 `restaurants` & `menu_items` (Catalog)
Lightweight supporting tables so customers can place real orders and dispatch knows the restaurant's GPS pickup coordinates.
- `restaurants.owner_user_id` ties a restaurant to its `RESTAURANT` user account (needed for ownership authorization in M1).
- `restaurants.latitude`, `longitude`: pickup point for distance & ETA calculations.

### 2.3 `riders` (M3 & M4)
Stores durable rider profile, availability, carrying capacity, and **latest** known snapshot.
- `user_id`: `UNIQUE NOT NULL REFERENCES users(id)`
- `is_online`: `boolean` — set `true` on ping, set `false` after 60s without ping.
- `availability_status`: `'AVAILABLE'`, `'BUSY'`, or `'OFFLINE'` (derived/synchronized with `is_online` and `active_order_count < max_capacity`).
- `active_order_count`: `INT NOT NULL DEFAULT 0 CHECK (active_order_count >= 0)`
- `max_capacity`: `INT NOT NULL DEFAULT 2 CHECK (max_capacity > 0)` (configurable)
- **Constraint guarantee:** `CHECK (active_order_count <= max_capacity)` — PostgreSQL itself refuses any bug that tries to exceed rider capacity!
- `version`: for optimistic locking (`@Version`).
- *Note:* We do **not** insert a new row here for every GPS ping — Redis holds hot pings (opt-in every 20s in the current frontend; 5s used in the illustrative scale calculation below); PostgreSQL stores the latest snapshot for durability and M7/M5 fallback.

### 2.4 `orders` & `order_items` (M2, M4, M5, M6, M7)
Core table representing each food delivery order.
- `status`: `CHECK (status IN ('PLACED','ACCEPTED','READY','PICKED_UP','DELIVERED','CANCELLED'))`
- `payment_status`: `CHECK (payment_status IN ('PENDING','SUCCEEDED','FAILED','REFUNDED'))`
- `assigned_rider_id`: `NULL` until a rider accepts in M4.
- `total_amount`: `NUMERIC(12, 2)` (never use `float`/`double` for money — avoids rounding errors!).
- `order_items`: stores `item_name_snapshot` and `unit_price_snapshot` so future menu price changes don't corrupt past orders.
- `version`: optimistic locking column.
- Key indexes:
  - `(customer_id, created_at DESC)` — fast "My Orders" & ownership checks
  - `(restaurant_id, status)` — restaurant dashboard
  - `(assigned_rider_id, status)` — rider active orders
  - `(status)` — dispatch monitoring

### 2.5 `order_status_history` (M2 & M7)
Append-only audit trail of every status change.
- Tracks `from_status`, `to_status`, `changed_by_user_id`, `changed_by_role`, `reason`, `created_at`.
- **Why it is super valuable:** Proves M2 state machine worked, helps debug bugs, and powers M7 (*"Why is my delivery late?"* — we can see exact timestamps for `PLACED`, `ACCEPTED`, `READY`, `PICKED_UP`!).

### 2.6 `dispatch_offers` (M4 — Critical Concurrency Table!)
Tracks every 30-second offer sent to a rider.
- `status`: `CHECK (status IN ('PENDING','ACCEPTED','REJECTED','EXPIRED','CANCELLED'))`
- `expires_at`: `offered_at + 30 seconds`
- `distance_km`: snapshot of distance at offer time (great for debugging & interview demo of Order 101!).
- **Critical safety indexes:**
  1. **Partial Unique Index (one winning rider per order):**
     ```sql
     CREATE UNIQUE INDEX ux_dispatch_offers_one_accepted_per_order
     ON dispatch_offers (order_id)
     WHERE status = 'ACCEPTED';
     ```
     *Even if there were a bug in application code, PostgreSQL physically prevents two offers for the same order from both becoming `ACCEPTED`!*
  2. **Prevent duplicate simultaneous pending offers to the same rider for the same order:**
     ```sql
     CREATE UNIQUE INDEX ux_dispatch_offers_order_rider_pending
     ON dispatch_offers (order_id, rider_id)
     WHERE status = 'PENDING';
     ```
  3. **One active `PENDING` offer per order (added in `V3`):**
     ```sql
     CREATE UNIQUE INDEX ux_dispatch_offers_one_pending_per_order
     ON dispatch_offers (order_id)
     WHERE status = 'PENDING';
     ```
  4. **Lookup & expiry indexes:** `(expires_at)` where `status = 'PENDING'`, `(rider_id, status, expires_at)` (`V3`), and `(order_id, offered_at ASC)` (`V3`).

### 2.6b `dispatch_jobs` (M4 — Added by `V3__dispatch_tracking.sql`)
Durable per-order dispatch state ensuring zero lost dispatch work across Redis outages, duplicate `READY` events, and application restarts.
- `order_id`: `UNIQUE NOT NULL REFERENCES orders(id) ON DELETE CASCADE`
- `status`: `CHECK (status IN ('PENDING','OFFERED','ASSIGNED','WAITING_FOR_RIDER','CANCELLED','FAILED'))`
- `attempt_count`: number of dispatch attempts performed so far
- `current_radius_km`: expands incrementally (`5.0 -> 10.0 -> 15.0 -> 20.0 km`) when no eligible rider is found
- `next_attempt_at`: indexed (`idx_dispatch_jobs_due` where `status IN ('PENDING','WAITING_FOR_RIDER')`) for fast recovery sweeps
- `last_error`: latest diagnostic reason (e.g., `"Location service (Redis) unavailable"` or `"Offer rejected by rider ..."`)
- `version`: optimistic locking column

### 2.7 `payments` (M6 — Guarded by `V4__payment_uniqueness_guard.sql`)
Tracks verified payment records (never stores card details or secrets).
- `provider_payment_id`: `UNIQUE NOT NULL` — prevents double-recording the same payment even under concurrent webhook retries.
- **`ux_payments_one_succeeded_per_order` (`V4` partial unique index):** `ON payments (order_id) WHERE status = 'SUCCEEDED'` — hard DB safety net preventing two different `provider_payment_id`s from both recording `SUCCEEDED` for the same order.
- `amount`: `NUMERIC(12, 2)` — compared against `orders.total_amount` via `BigDecimal.compareTo`.
- `status`: `'PENDING'`, `'SUCCEEDED'`, `'FAILED'`, `'REFUNDED'`.

### 2.8 `webhook_events` (M6 — Verified Events Only)
Replay protection & audit log for **verified** incoming webhooks.
- `event_id`: `UNIQUE NOT NULL` — claimed via `INSERT ... ON CONFLICT (event_id) DO NOTHING`. Duplicate verified retries return HTTP `200 OK` without reprocessing.
- **Anti-poisoning rule:** Invalid/forged/expired requests fail with `401` and are **never** inserted into `webhook_events`, preventing attackers from blocking legitimate future events sharing an `event_id`.

### 2.9 `idempotency_keys` (M2 — Updated by `V2`)
Prevents duplicate orders when a client retries after a flaky mobile network timeout or fires concurrent duplicate requests.
- **`V2__scope_idempotency_key_uniqueness.sql`:** Replaced the initial global `UNIQUE (idempotency_key)` constraint with `uq_idempotency_keys_user_endpoint_key` — `UNIQUE (user_id, endpoint, idempotency_key)`. This prevents Customer B from colliding with or seeing Customer A's cached response when both send the same key string (e.g., `"order-1"`).
- `request_hash`: SHA-256 hex digest of the canonicalized request payload (sorted, merged item quantities). Reusing a key with a *different* body returns **`409 Conflict`**.
- `response_status` + `response_body` (`JSONB`): returned verbatim on safe retries with header `Idempotency-Replayed: true`.
- `expires_at`: defaults to `NOW() + 24 hours` (`ORDER_IDEMPOTENCY_TTL_HOURS`).

---

## 3. Why Not Store Every 5-Second GPS Ping in PostgreSQL?

With 500–1,000 active riders sending pings every 5 seconds, that is **8.6–17.3 million rows per day**.
- PostgreSQL excels at transactions and structured history, not high-frequency ephemeral coordinates.
- **Solution:** Hot pings go to **Redis GEO** (in RAM, O(log N) queries). PostgreSQL keeps only the rider's latest snapshot (`last_lat`, `last_lng`, `last_ping_at`) synced periodically or on key events (like pickup/delivery), plus optional future batched history if analytics are ever needed.

