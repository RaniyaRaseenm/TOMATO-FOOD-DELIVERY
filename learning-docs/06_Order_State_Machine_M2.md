# 06 — Module M2: Order State Machine & Idempotency

> **Status:** **Implemented & Verified** — Maven build (`BUILD SUCCESS`), `74/74` tests passing (including `20` new M2 tests), Flyway `V2__scope_idempotency_key_uniqueness.sql` applied, and `36` live HTTP assertions + 5-thread concurrent duplicate `Idempotency-Key` burst + PostgreSQL checks verified on port `8081`.
> **PDF Priority:** **Critical** | **Estimated Marks Category:** `State and ...` (**15 marks**)

---

## 1. Purpose

Guarantee that every order moves only through **valid, legal lifecycle states** (never jumping backwards or skipping steps), supports **safe cancellation rules**, and handles **duplicate client retries (idempotency)** without creating duplicate orders.

Real-world analogy: A package tracking stamp card. You can't stamp "Delivered" before "Picked Up", and you can't un-stamp "Delivered" back to "Preparing".

---

## 2. Requirements from the PDF (p. 3–4)

- Legal forward path:
  `PLACED -> ACCEPTED -> READY -> PICKED_UP -> DELIVERED`
- Explicit examples from PDF:
  - `PLACED -> ACCEPTED`: **Valid**
  - `ACCEPTED -> READY`: **Valid**
  - `PLACED -> DELIVERED`: **Invalid**
  - `DELIVERED -> ACCEPTED`: **Invalid**
- **Cancellation rules** must also be implemented.
- **Idempotency** (PDF p. 3 table: *"Order state machine and idempotency"*).
- Link to M6: **Only accept the order after successful payment.**

---

## 3. Complete State Machine Diagram (Proposed Cancellation Rules)

> **Approved Cancellation Policy:** Cancellation must run **transactionally**. When cancellation is allowed (`PLACED`, `ACCEPTED`, `READY`), any active dispatch offers (`PENDING`/`ACCEPTED`) and rider assignments/capacity counts are safely released inside the same database transaction. Cancellation after `PICKED_UP` and `DELIVERED` is strictly prevented.

```mermaid
stateDiagram-v2
    [*] --> PLACED: Customer creates order (Idempotency-Key)
    PLACED --> ACCEPTED: Restaurant accepts (requires payment=SUCCEEDED)
    ACCEPTED --> READY: Restaurant marks food ready (triggers M4 dispatch)
    READY --> PICKED_UP: Assigned rider picks up food
    PICKED_UP --> DELIVERED: Assigned rider delivers food

    PLACED --> CANCELLED: Customer / Restaurant / Admin
    ACCEPTED --> CANCELLED: Restaurant / Admin (or Customer with penalty/policy note)
    READY --> CANCELLED: Admin / Restaurant only (cancels pending dispatch offers)

    DELIVERED --> [*]
    CANCELLED --> [*]
```

### Proposed Allowed Transitions Matrix

| From State | To State | Allowed? | Who Can Trigger | Side Effects |
| --- | --- | --- | --- | --- |
| *(none)* | `PLACED` | Yes | `CUSTOMER` | Record order + items, `payment_status = PENDING` |
| `PLACED` | `ACCEPTED` | Yes *(only if `payment_status == SUCCEEDED`)* | Owning `RESTAURANT`, `ADMIN` | Notify live tracking (M5) |
| `ACCEPTED` | `READY` | Yes | Owning `RESTAURANT`, `ADMIN` | Publish job to Redis Streams (`dispatch:stream`) (M4) + notify M5 |
| `READY` | `PICKED_UP` | Yes | Assigned `RIDER`, `ADMIN` | Notify M5 + update ETA |
| `PICKED_UP` | `DELIVERED` | Yes | Assigned `RIDER`, `ADMIN` | Decrement rider `active_order_count`, notify M5 |
| `PLACED` | `CANCELLED` | Yes | Owning `CUSTOMER`, owning `RESTAURANT`, `ADMIN` | Record reason; mark refund needed if paid |
| `ACCEPTED` | `CANCELLED` | Yes | Owning `RESTAURANT`, `ADMIN` *(customer rule TBD)* | Record reason; notify M5 |
| `READY` | `CANCELLED` | Yes | `ADMIN`, owning `RESTAURANT` | Cancel any `PENDING`/`ACCEPTED` dispatch offer & free rider capacity |
| `PICKED_UP` | `CANCELLED` | **No** *(except Admin override if approved)* | — | Food already in transit |
| `DELIVERED` | Any | **No** | — | Terminal state |
| `CANCELLED` | Any | **No** | — | Terminal state |
| Any skip/backward jump | e.g., `PLACED -> DELIVERED`, `DELIVERED -> ACCEPTED` | **No (`409 Conflict`)** | — | Rejected & unchanged |

---

## 4. What Is Idempotency? (Simple Explanation)

Suppose you tap **"Place Order"** on a flaky 4G train connection. The server creates Order `#101`, **but the response gets lost on the way back to your phone**. Your phone automatically retries the request.

- **Without idempotency:** You get **two orders** (`#101` and `#102`) and pay twice!
- **With idempotency:** Your phone sends `Idempotency-Key: abc-123`. On the retry, the server sees `abc-123` already exists in `idempotency_keys`, skips creating a new order, and returns the exact same saved `201` response for Order `#101`!
- **Safety check:** If the client reuses `abc-123` with a *different* request body (checked via SHA-256 `request_hash`), the server rejects it with `409 Conflict` / `422`.

---

## 5. Files and Classes Involved

- **Migration:** [V2__scope_idempotency_key_uniqueness.sql](file:///c:/TOMATO-FOOD-DELIVERY/src/main/resources/db/migration/V2__scope_idempotency_key_uniqueness.sql) — scopes `idempotency_keys` uniqueness to `(user_id, endpoint, idempotency_key)` (leaving `V1` untouched).
- **Entities & Enums:** [OrderStatus.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/order/OrderStatus.java), [PaymentStatus.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/order/PaymentStatus.java), [Order.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/order/Order.java) (`@Version`, `BigDecimal totalAmount`), [OrderItem.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/order/OrderItem.java) (name/price snapshots), [OrderStatusHistory.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/order/OrderStatusHistory.java).
- **Repositories:** [OrderRepository.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/order/OrderRepository.java), [OrderItemRepository.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/order/OrderItemRepository.java), [OrderStatusHistoryRepository.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/order/OrderStatusHistoryRepository.java).
- **Core Logic & Seam:** [OrderStateMachine.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/order/OrderStateMachine.java), [IdempotencyService.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/order/IdempotencyService.java), [OrderService.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/order/OrderService.java), [OrderStatusChangedEvent.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/order/OrderStatusChangedEvent.java).
- **Controller & DTOs:** [OrderController.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/order/OrderController.java), `CreateOrderRequest`, `OrderItemRequest` (no client price/total fields), `CancelOrderRequest`, `OrderResponse`, `OrderItemResponse`, `OrderStatusHistoryResponse`.
- **Exception Handling:** Updated [GlobalExceptionHandler.java](file:///c:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/common/exception/GlobalExceptionHandler.java) to map `ObjectOptimisticLockingFailureException` to HTTP `409 Conflict`.

## 6. Important Methods and Their Responsibilities

- `OrderStateMachine.assertTransitionAllowed(from, to)` — checks the central `EnumMap<OrderStatus, Set<OrderStatus>>` and throws `409 Conflict` for illegal skips or backward jumps.
- `OrderStateMachine.assertCanCancel(currentStatus, callerRole)` — checks transition legality first (`PICKED_UP`/`DELIVERED`/`CANCELLED` -> `409`), then role rules (`CUSTOMER` allowed only in `PLACED`, otherwise `403`).
- `IdempotencyService.computeCreateOrderHash(...)` — builds a canonical SHA-256 digest using sorted, merged item quantities so reordering items produces the same hash while changing quantity/address/item produces a different hash.
- `IdempotencyService.tryClaim(...)` — runs `INSERT ... ON CONFLICT (user_id, endpoint, idempotency_key) DO NOTHING` inside the active transaction so PostgreSQL serializes concurrent duplicate requests cleanly without leaving zombie locks on rollback.
- `OrderService.createOrder(...)` — blocks non-customers (`403`), handles idempotency lookup/claim/replay, verifies restaurant exists (`404`) and is open (`409`), validates menu items belong to that restaurant (`400`) and are available (`409`), computes `totalAmount` on the server with `BigDecimal`, persists `Order`, `OrderItem` snapshots, initial `OrderStatusHistory`, and completes the idempotency record atomically.
- `OrderService.acceptOrder/markReady/markPickedUp/markDelivered/cancelOrder` — enforce ownership & role checks, validate the state machine, enforce `payment_status == SUCCEEDED` before `ACCEPTED` (configurable via `ORDER_REQUIRE_PAYMENT_BEFORE_ACCEPT`, default `true`), append audit history, and publish `OrderStatusChangedEvent` for future M4/M5 listeners.

## 7. API Request and Response Examples

Verified live on `http://localhost:8081`:
- **Create order (with tampered price ignored):**
  - `POST /api/orders` with `Idempotency-Key: m2-idem-seq-1` and body `{ "restaurantId": "...", "items": [{ "menuItemId": "<pizza>", "quantity": 2, "price": 0.01 }, { "menuItemId": "<naan>", "quantity": 1 }], "totalAmount": 0.01, "deliveryAddress": "99 Residency Rd", "deliveryLat": 12.9716, "deliveryLng": 77.5946 }`
  - Response: `201 Created`, `status: "PLACED"`, `paymentStatus: "PENDING"`, `totalAmount: 658.00` (computed on server from PostgreSQL prices: `2 × 299.00 + 1 × 60.00`).
- **Duplicate replay:** Same key + same payload -> `201 Created`, header `Idempotency-Replayed: true`, exact same `order.id`.
- **Same key + different payload:** `409 Conflict` (`Idempotency-Key was already used with a different request payload`).
- **Same key by a different user:** `201 Created`, creates a separate order (thanks to `V2` per-user uniqueness).
- **Accept before payment succeeds:** `PATCH /api/orders/{id}/accept` -> `409 Conflict`.
- **Illegal jumps:** `PATCH /api/orders/{id}/deliver` from `PLACED` or `/accept` from `DELIVERED` -> `409 Conflict`.
- **Order history:** `GET /api/orders/{id}/history` -> `200 OK` returning chronological transitions `PLACED -> ACCEPTED -> READY -> PICKED_UP -> DELIVERED`.

## 8. Database Tables Involved

- `orders` (with `@Version` optimistic locking)
- `order_items` (name and unit-price snapshots)
- `order_status_history` (append-only transition audit trail)
- `idempotency_keys` (updated by `V2__scope_idempotency_key_uniqueness.sql` to `UNIQUE (user_id, endpoint, idempotency_key)`)

## 9. How the Implementation Works Step by Step

1. **Idempotent Claim (inside `@Transactional`):** If `Idempotency-Key` is provided, `OrderService` checks for an active saved response (`expires_at >= NOW()`). If absent, it removes any expired row and attempts `INSERT ... ON CONFLICT DO NOTHING`. If two requests race at the exact same millisecond, PostgreSQL blocks the second request on the unique index until the first commits or rolls back; on commit, the second reads the committed result and replays it verbatim.
2. **Server-Side Validation & Pricing:** `OrderService` merges duplicate line items, verifies the restaurant exists and is open, confirms every menu item belongs to that restaurant and is available, and computes `totalAmount` strictly from PostgreSQL `menu_items.price` using `BigDecimal`.
3. **Persistence & Event Seam:** Saves `Order`, `OrderItem` snapshots, and the initial `null -> PLACED` `OrderStatusHistory` row; stores the finalized `201` JSON inside `idempotency_keys`; and publishes `OrderStatusChangedEvent` so M4 (dispatch) and M5 (tracking) can subscribe later without modifying `OrderService`.
4. **Controlled Transitions:** Every `PATCH` transition verifies caller role and ownership, validates `OrderStateMachine`, checks the payment gate on `PLACED -> ACCEPTED`, updates `orders` with `@Version` optimistic locking, records `order_status_history`, and publishes `OrderStatusChangedEvent`.

## 10. Why Particular Technical Decisions Were Made

- **Single central State Machine validator (`Map<OrderStatus, Set<OrderStatus>>`):** Impossible for a controller to accidentally bypass transition rules with a raw `order.setStatus(...)`.
- **Optimistic locking (`@Version`) + conditional DB update:** If two requests try to transition the same order simultaneously (e.g., Customer cancels at the exact millisecond Restaurant clicks `READY`), only one succeeds and the other gets `409 Conflict`.
- **Separate `order_status_history` table:** Full auditability and powers M7 (*"Why is my delivery late?"*).

## 11. Possible Errors and Edge Cases

- `PLACED -> DELIVERED` -> `409 Conflict`
- `DELIVERED -> ACCEPTED` -> `409 Conflict`
- `PLACED -> ACCEPTED` before payment webhook confirms payment (M6) -> `409 Conflict`
- Cancelling an already `PICKED_UP` or `DELIVERED` order -> `409 Conflict`
- Duplicate `POST /api/orders` with same `Idempotency-Key` and same body -> returns original response (no duplicate row)
- Same `Idempotency-Key` with *different* body -> `409 Conflict` / `422 Unprocessable Entity`
- Rider who is NOT assigned tries to mark `PICKED_UP` or `DELIVERED` -> `403 Forbidden`

## 12. Tests and Their Results

**Maven Build (`mvn -B clean package`):** `BUILD SUCCESS` (`31.853 s`) — **`74` tests run, `0` failures, `0` errors, `0` skipped** (all 54 Phase 0/M1 tests preserved + 20 new M2 tests):

| Test Class | Tests | Result | Coverage |
| --- | --- | --- | --- |
| `OrderStateMachineTest` | `3` | PASS | Forward transitions, illegal skips/backward jumps (`409`), full cancellation matrix for all 4 roles |
| `IdempotencyServiceTest` | `4` | PASS | Key validation, canonical SHA-256 hashing independent of order/formatting, mismatch `409`, in-progress `409` |
| `OrderServiceTest` | `8` | PASS | Server-side total + merged items, validation/closed/wrong-item/unavailable/qty checks, duplicate replay & simulated concurrent race, different-payload `409`, payment gate + full lifecycle, role/ownership isolation, cancellation rules, `listMyOrders` |
| `OrderSecurityWebMvcTest` | `5` | PASS | Auth `401`, replay header `Idempotency-Replayed: true`, validation & bad UUID `400`, role matrix `403`, optimistic lock `409`, `/history` `200` |
| Phase 0 & M1 test classes (11 classes) | `54` | PASS | All preserved and passing |

**Live HTTP & PostgreSQL Concurrency Verification (Port `8081`):**
- Flyway `V2` applied cleanly (`flyway_schema_history`: `1:true, 2:true`), Hibernate `ddl-auto: validate` passed for all 7 entities, zero stderr output.
- **`36/36` HTTP assertions passed**, including:
  - Server-side total `658.00` (client-sent `0.01` price/total ignored)
  - Sequential replay returned `201` + `Idempotency-Replayed: true` + identical `order.id`
  - Same key with different payload returned `409 Conflict`
  - Customer B reusing the exact same key string got a distinct `201` order (`V2` per-user isolation)
  - **5-thread concurrent duplicate burst:** all 5 threads returned `201`, all returned the exact same `order.id`, and PostgreSQL stored exactly `1` `idempotency_keys` row and `1` order
  - Payment gate blocked `PLACED -> ACCEPTED` (`409`) while `PENDING`; after simulating M6 `payment_status='SUCCEEDED'` and M4 rider assignment in DB, verified full lifecycle `PLACED -> ACCEPTED -> READY -> PICKED_UP -> DELIVERED` in `/history`
  - Unassigned/wrong rider (`403`), cross-restaurant (`403`), cross-customer (`403`), `CUSTOMER` cancel on `ACCEPTED` (`403`), `ADMIN` cancel on `PICKED_UP` (`409`), `ACCEPT` from `DELIVERED` (`409`)
  - All temporary smoke-test rows were deleted afterward, leaving PostgreSQL clean with only the seeded catalog.

## 13. Real-World Example

A restaurant tablet glitches and sends `PATCH /api/orders/101/ready` twice within 200ms. Because the state machine accepts `ACCEPTED -> READY` only once (using optimistic locking / conditional update), the second request does **not** trigger a duplicate dispatch event into Redis Streams!

