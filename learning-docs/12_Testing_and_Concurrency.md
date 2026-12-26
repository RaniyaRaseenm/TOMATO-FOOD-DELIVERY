# 12 — Testing & Concurrency Strategy

> **Status:** **M1–M7 & Phase 8 Verified — Final Suite: `182/182` tests passed across `43` test classes (`0` failures, `0` errors, `0` skipped) + live Docker stack (`tomato-app`, `tomato-postgres`, `tomato-redis`) healthy on port `8081`.**

---

## 1. Required Testing Stack (From PDF p. 7)

- **JUnit 5** — test runner and assertions
- **Mockito** — mocking dependencies for fast unit tests
- *(Recommended optional addition for real DB/Redis concurrency tests: running against Docker Compose PostgreSQL/Redis or Testcontainers — will confirm before adding.)*

---

## 2. Why Unit Tests Alone Are NOT Enough for Tomato

Mockito mocks are great for testing business logic (e.g., state machine rules, HMAC math), **but mocks cannot prove database locking works!**

To prove that **"two riders accepting the same order simultaneously results in exactly one winner"**, we must run a **real concurrent integration test** with multiple threads (`ExecutorService` + `CountDownLatch`) hitting **real PostgreSQL** at the exact same instant!

---

## 3. Test Matrix (M1–M7 — All Verified)

| Module | Test Type | Scenario to Test | Expected Result | Status |
| --- | --- | --- | --- | --- |
| **M1** | Unit / MockMvc | Customer calls `POST /api/riders/location` | `403 Forbidden` | `[x] Verified` |
| **M1** | Unit / MockMvc | Rider B calls `GET /api/offers/{riderAOfferId}` | `403 Forbidden` | `[x] Verified` |
| **M1** | Unit / MockMvc | Missing / expired / tampered JWT | `401 Unauthorized` | `[x] Verified` |
| **M1** | Unit / MockMvc | Self-register with `role = ADMIN` | Rejected (`403`/`400`) | `[x] Verified` |
| **M2** | Unit | Valid path `PLACED -> ACCEPTED -> READY -> PICKED_UP -> DELIVERED` | All allowed | `[x] Verified` |
| **M2** | Unit | Illegal jumps: `PLACED -> DELIVERED`, `DELIVERED -> ACCEPTED` | Rejected (`409 Conflict`) | `[x] Verified` |
| **M2** | Unit | Cancellation rules before/after `PICKED_UP` | Allowed early; blocked after pickup | `[x] Verified` |
| **M2** | Integration | Same `Idempotency-Key` sent twice on `POST /api/orders` | Exactly 1 order created; same response returned | `[x] Verified` |
| **M2** | Integration | Same `Idempotency-Key` with *different* body | Rejected (`409`/`422`) | `[x] Verified` |
| **M3** | Integration | Rider pings -> `GEOSEARCH` returns nearest riders ascending | Correct distance order (Order 101 scenario!) | `[x] Verified` |
| **M3** | Unit / Integration | Invalid lat/lng (e.g. `lat = 200`, `NaN`, `Infinity`) | `400 Bad Request` | `[x] Verified` |
| **M3** | Integration | Rider silent for >60s -> cleanup job runs | Marked `OFFLINE`, removed from `riders:geo` | `[x] Verified` |
| **M4** | Integration | Order 101 scenario: Rider C (0.5km Busy), A (1km Avail), B (2km Avail) | Skips C, offers A; after 30s/reject offers B | `[x] Verified` |
| **M4** | **Concurrency** | **5 threads accept the exact same order simultaneously** | **Exactly 1 succeeds (`200`), 4 fail (`409`), DB has 1 assigned rider & 1 `ACCEPTED` offer** | `[x] Verified` |
| **M4** | **Concurrency** | **1 rider with 1 capacity slot left accepts 2 orders simultaneously** | **Exactly 1 succeeds; `active_order_count == 2` (`BUSY`)** | `[x] Verified` |
| **M4** | **Concurrency** | **5 threads trigger dispatch for the same order simultaneously** | **Only 1 `PENDING` offer created (`ux_dispatch_offers_one_pending_per_order`)** | `[x] Verified` |
| **M4** | **Concurrency** | **Accept & reject racing on the same offer** | **Exactly 1 succeeds, 1 returns `409`; DB ends fully consistent** | `[x] Verified` |
| **M4** | Integration | Rider accepts after 30s expiry timestamp | Rejected (`409 Conflict`) | `[x] Verified` |
| **M5** | Integration | Connect to `GET /api/orders/{id}/track` SSE stream | Receives initial snapshot + live status/location/ETA updates | `[x] Verified` |
| **M5** | Integration (Real Pub/Sub) | `tomato.tracking.pubsub-enabled=true` over `order:tracking:<id>` | Receives `location-updated`, `eta-updated`, `tracking-unavailable`, and `DELIVERED` close via real Redis Pub/Sub | `[x] Verified` |
| **M5** | Unit / Concurrency | Haversine ETA, `TrackingEventListener`, `TrackingPubSubBridge`, concurrent SSE register/cap/terminal cleanup | Accurate ETAs, dedup, local fallback on Redis outage, zero exceptions/leaks | `[x] Verified` |
| **M5** | MockMvc | Customer B / `RESTAURANT` / `RIDER` try to track Customer A's order | `403 Forbidden` JSON (even with `Accept: text/event-stream`) | `[x] Verified` |
| **M6** | Unit / Integration | Valid HMAC-SHA256 webhook | `200 OK`, payment saved, order becomes eligible for `ACCEPTED` | `[x] Verified` |
| **M6** | Unit / Integration | Tampered payload or wrong secret (forged request) | Rejected (`401 Unauthorized`), never inserted in `webhook_events` | `[x] Verified` |
| **M6** | Unit / Integration | Expired/future timestamp (>300s) | Rejected (`401 Unauthorized`) | `[x] Verified` |
| **M6** | **Concurrency** | Same signed `event_id` / `provider_payment_id` / competing `SUCCEEDED` sent concurrently (5 threads) | Exactly 1 processed; duplicate returns `200 OK` (`duplicate: true`); `V4` enforces at most 1 `SUCCEEDED` payment per order | `[x] Verified` |
| **M6** | Integration | Restaurant calls `accept` before payment `SUCCEEDED` | Rejected (`409 Conflict`); unlocked (`200`) after valid webhook; late `FAILED` never downgrades `SUCCEEDED` | `[x] Verified` |
| **M7** | Unit / Integration | Ask *"Where is my order?"*, *"When will it arrive?"*, *"Why is it late?"* | Answers match exact DB/Redis facts; `grounded=true` | `[x] Verified` |
| **M7** | Unit | No rider assigned / no ETA yet / tracking unavailable | Explicitly states unavailable (never invents!) | `[x] Verified` |
| **M7** | Unit | Optional `OpenAiCompatibleLlmClient` timeouts, HTTP errors, malformed JSON, hallucinated status/ETA/coords/UUID/secret | Rejected & falls back to `grounded-fallback` | `[x] Verified` |
| **M7** | MockMvc / Integration | Customer B, `RESTAURANT`, `RIDER` ask about Customer A's order; prompt injection referencing another real order | `403 Forbidden`; injection skips LLM & never leaks other order/PII | `[x] Verified` |

---

## 4. How the Double-Accept Concurrency Test Works (Beginner Explanation)

Imagine lining up 2 (or 10) runners behind a starting tape:
1. Create a `CountDownLatch(1)` — the **starting gun**.
2. Create an `ExecutorService` with `N` threads.
3. Each thread waits on `startGun.await()`.
4. Call `startGun.countDown()` — **all threads fire `acceptOffer(...)` at the exact same instant!**
5. Count how many threads succeeded vs. got `409 Conflict`.
6. **Assert:**
   - `successCount == 1`
   - `conflictCount == N - 1`
   - Query PostgreSQL directly: `order.assigned_rider_id` is set, only **1** `dispatch_offers` row has `status = 'ACCEPTED'`, and the winning rider's `active_order_count` incremented by **exactly 1**!

---

## 5. Actual Test Results Log

### Phase 0 — Unit & Slice Tests (Executed `2026-12-24 00:00 IST`)

Command executed: `mvn -B clean package` (Apache Maven `3.10.3`, Eclipse Adoptium Java `21.0.13.1`, Spring Boot `3.4.5`).

| Test Class | Tests Run | Failures | Errors | Skipped | Time | What Was Verified |
| --- | --- | --- | --- | --- | --- | --- |
| `com.tomato.common.exception.GlobalExceptionHandlerTest` | 3 | 0 | 0 | 0 | `1.721 s` | `404`, `409`, and safe `500` JSON responses without leaking internal messages |
| `com.tomato.common.health.HealthCheckControllerTest` | 3 | 0 | 0 | 0 | `2.362 s` | `200 UP` when both DB & Redis respond; `503 DOWN` when either fails |
| `com.tomato.common.health.HealthEndpointSecurityTest` | 2 | 0 | 0 | 0 | `3.255 s` | `/api/health` is public; `/api/orders/101` is blocked (`403`) by baseline security |
| `com.tomato.config.TomatoPropertiesTest` | 1 | 0 | 0 | 0 | `0.070 s` | Approved defaults bind cleanly (`maxCapacity=2`, `offline=60s`, `offerTimeout=30s`, `webhookMaxAge=300s`) |
| **Total** | **9** | **0** | **0** | **0** | — | **`BUILD SUCCESS` (`48.791 s`)** |

### Phase 0 — Live Infrastructure & Smoke Verification (Executed `2026-12-24 00:18–00:20 IST`)

| Check | Command / Endpoint | Verified Result |
| --- | --- | --- |
| Docker Compose startup | `docker compose up -d postgres redis --wait` | **PASS** — `tomato-postgres` (`postgres:16-alpine`) & `tomato-redis` (`redis:7-alpine`) both `healthy` |
| PostgreSQL readiness | `docker exec tomato-postgres pg_isready -U tomato -d tomato` | **PASS** — `/run/postgresql:5432 - accepting connections` |
| PostgreSQL query | `docker exec tomato-postgres psql -U tomato -d tomato -c "SELECT 1;"` | **PASS** — returned `1` (`1 row`) |
| Redis ping | `docker exec tomato-redis redis-cli ping` | **PASS** — `PONG` |
| Flyway migration (boot #1) | `V1__initial_schema.sql` via Spring Boot | **PASS** — applied `v1` in `0.341 s`; `12` public tables (`11` app + `flyway_schema_history`) |
| Flyway idempotency (boot #2) | Restart Spring Boot | **PASS** — `Schema "public" is up to date. No migration necessary.` |
| Custom health endpoint | `GET http://localhost:8081/api/health` | **PASS** — `HTTP 200`, `{"service":"tomato-food-delivery","status":"UP",...,"dependencies":{"postgresql":"UP","redis":"UP"}}` |
| Actuator health endpoint | `GET http://localhost:8081/actuator/health` | **PASS** — `HTTP 200`, `db=UP (PostgreSQL)`, `redis=UP (7.4.12)`, `diskSpace=UP`, `ping=UP`, `ssl=UP` |

> **Local Environment Note:** Default port `8080` is already bound on this Windows machine by an unrelated `Tomcat10` service (PID `6004`). It was left untouched; live endpoint verification ran on `--server.port=8081`, and the temporary Spring Boot process was cleanly stopped afterwards.

### Phase 4 (M4) — Full Suite & Real PostgreSQL/Redis Concurrency Results (Executed `2026-12-24 09:38–09:40 IST`)

Command executed: `C:\tools\apache-maven\bin\mvn.cmd -o -B clean package` (JDK `21.0.13.1`, Spring Boot `3.4.5`). Result: **`BUILD SUCCESS` (`43.936 s`), `122/122` tests passed (`0` failures, `0` errors, `0` skipped)**.

| Module | Test Class | Tests Run | Result |
| --- | --- | --- | --- |
| Auth / Foundation | `AdminBootstrapRunnerTest`, `AuthSecurityWebMvcTest`, `AuthServiceTest`, `JwtServiceTest`, `GlobalExceptionHandlerTest`, `HealthCheckControllerTest`, `HealthEndpointSecurityTest`, `TomatoPropertiesTest` | `37` | `PASS` |
| Restaurant Catalog | `RestaurantSecurityWebMvcTest`, `RestaurantServiceTest`, `SampleDataSeederTest` | `17` | `PASS` |
| Orders (M2) | `IdempotencyServiceTest`, `OrderSecurityWebMvcTest`, `OrderServiceTest`, `OrderStateMachineTest` | `20` | `PASS` |
| Rider Location (M3) | `RiderLocationRedisRepositoryIntegrationTest` (2), `RiderLocationRedisRepositoryTest` (2), `RiderOfflineDetectionJobTest` (5), `RiderSecurityWebMvcTest` (5), `RiderServiceTest` (12) | `26` | `PASS` |
| Dispatch (M4) | `DispatchConcurrencyIntegrationTest` (6 — real PG+Redis), `DispatchEngineTest` (5), `DispatchOfferServiceTest` (5), `DispatchOrderEventListenerTest` (3), `DispatchSecurityWebMvcTest` (3) | `22` | `PASS` |

**Live Bug Caught & Fixed by Real PostgreSQL Concurrency Tests:**
Pre-loading `Rider` and `DispatchOffer` entities into Hibernate's L1 cache before acquiring the `orders` `PESSIMISTIC_WRITE` lock caused waiting threads to see stale `@Version` values and throw `ObjectOptimisticLockingFailureException`. Switching the pre-lock ownership reads to scalar UUID projections (`findIdByUserId`, `findOfferTargetById`) ensured every thread reads fresh committed rows under the lock and returns clean `409 Conflict` responses.

**Live Verification on Port `8081` (`33/33` assertions passed):**
- Flyway `1:true,2:true,3:true`; Redis Streams `dispatch:stream` enabled.
- `401`/`403` security matrix verified (`CUSTOMER`, `RESTAURANT`, `ADMIN`, cross-rider `403`).
- Payment gate blocked unpaid order acceptance (`409`).
- Async dispatch skipped closer `BUSY` Rider C and offered Rider A; rejection fallback excluded A and offered B.
- **5 simultaneous HTTP `POST /api/offers/{id}/accept` requests returned `200,409,409,409,409`.**
- Rider B capacity moved `0 -> 1` on accept and back `1 -> 0` on `DELIVERED`.
- Expired offer accept returned `409`; recovery sweep expired A and offered B; cancelling a `READY` order cancelled both pending offer and `dispatch_jobs` row.

---

### Phase 5 (M5) — Full Suite & Real Redis Pub/Sub Results (Executed `2026-12-24 21:37–21:38 IST`)

Command executed: `C:\tools\apache-maven\bin\mvn.cmd -o -B clean package` (JDK `21.0.13.1`, Spring Boot `3.4.5`). Result: **`BUILD SUCCESS` (`53.924 s`), `148/148` tests passed (`0` failures, `0` errors, `0` skipped)**.

| Module | Test Class | Tests Run | Result |
| --- | --- | --- | --- |
| Auth / Foundation | `AdminBootstrapRunnerTest` (3), `AuthSecurityWebMvcTest` (11), `AuthServiceTest` (9), `JwtServiceTest` (5), `GlobalExceptionHandlerTest` (3), `HealthCheckControllerTest` (3), `HealthEndpointSecurityTest` (2), `TomatoPropertiesTest` (1) | `37` | `PASS` |
| Restaurant Catalog | `RestaurantSecurityWebMvcTest` (6), `RestaurantServiceTest` (8), `SampleDataSeederTest` (3) | `17` | `PASS` |
| Orders (M2) | `IdempotencyServiceTest` (4), `OrderSecurityWebMvcTest` (5), `OrderServiceTest` (8), `OrderStateMachineTest` (3) | `20` | `PASS` |
| Rider Location (M3) | `RiderLocationRedisRepositoryIntegrationTest` (2), `RiderLocationRedisRepositoryTest` (2), `RiderOfflineDetectionJobTest` (6), `RiderSecurityWebMvcTest` (5), `RiderServiceTest` (13) | `28` | `PASS` |
| Dispatch (M4) | `DispatchConcurrencyIntegrationTest` (6 — real PG+Redis), `DispatchEngineTest` (5), `DispatchOfferServiceTest` (5), `DispatchOrderEventListenerTest` (3), `DispatchSecurityWebMvcTest` (3) | `22` | `PASS` |
| Tracking (M5) | `EtaCalculatorTest` (3), `SseEmitterRegistryTest` (6), `TrackingServiceTest` (3), `TrackingSecurityWebMvcTest` (3), `TrackingEventListenerTest` (4), `TrackingPubSubBridgeTest` (3), `TrackingIntegrationTest` (1 — real PG+Redis), `TrackingPubSubIntegrationTest` (1 — real PG + **real Redis Pub/Sub**) | `24` | `PASS` |
| **Total** | **33 test classes** | **148** | **`0` fail / `0` err / `0` skip** |

**Bugs Caught & Fixed During Phase 5:**
1. **4 invalid Java multi-catch blocks** in `SseEmitterRegistry.java` (`IllegalStateException` subclass of `RuntimeException`).
2. **SSE error content-negotiation bug:** Requests with `Accept: text/event-stream` hitting `403 Forbidden` (`ForbiddenException`) or `404 Not Found` threw `HttpMediaTypeNotAcceptableException` (HTTP `500`) in `GlobalExceptionHandler`. Fixed by clearing `PRODUCIBLE_MEDIA_TYPES_ATTRIBUTE` and writing JSON directly for SSE-only `Accept` headers.
3. **Concurrent SSE cleanup races:** Hardened `SseEmitterRegistry` with per-key atomic `compute`/`computeIfPresent`/`remove` transitions and `EmitterEntry` idempotency guards (zero global locks / zero `synchronized` blocks).

**Live Verification on Port `8081` (`27/27` assertions passed):**
- `401`/`403`/`404` JSON responses verified on SSE `/track` (including `Accept: text/event-stream`).
- Verified immediate `tracking-snapshot`, M4 dispatch -> `PICKED_UP`, `eta-updated`, simultaneous `ADMIN` stream, closer GPS ping ETA decrease, offline `tracking-unavailable`, reconnection fresh snapshot, `DELIVERED`/`CANCELLED` terminal close, and live Redis `PSUBSCRIBE order:tracking:*` traffic.

---

### Phase 6 (M6) — Full Suite & Real PostgreSQL Concurrency Results (Executed `2026-12-24 21:56–21:57 IST`)

Command executed: `C:\tools\apache-maven\bin\mvn.cmd -o -B clean package` (JDK `21.0.13.1`, Spring Boot `3.4.5`). Result: **`BUILD SUCCESS` (`01:02 min`), `163/163` tests passed (`0` failures, `0` errors, `0` skipped)** across `37` test classes.

| Module | Test Classes | Tests Run | Result |
| --- | --- | --- | --- |
| M1–M5 Regression | `33` existing test classes | `148` | `PASS` |
| Payment (M6) | `WebhookSignatureVerifierTest` (4), `PaymentWebhookServiceTest` (6), `PaymentSecurityWebMvcTest` (2), `PaymentWebhookConcurrencyIntegrationTest` (3 — real PG + Flyway `V4`) | `15` | `PASS` |
| **Total** | **37 test classes** | **163** | **`0` fail / `0` err / `0` skip** |

**PostgreSQL Concurrency & Security Checks Verified:**
- Flyway `V4` partial unique index `ux_payments_one_succeeded_per_order` confirmed in `pg_indexes` and directly rejects a second `SUCCEEDED` insert (`DataIntegrityViolationException`).
- 5-thread concurrent identical `event_id` → `1` processed, `4` idempotent `200 OK` (`duplicate: true`), `1` `payments` row, `1` `webhook_events` row.
- 5-thread concurrent duplicate `provider_payment_id` (different `event_id`s) → `1` `payments` row.
- 5-thread concurrent competing `SUCCEEDED` payments (different `event_id`s & `provider_payment_id`s) → `1` `SUCCEEDED` row.
- Forged webhook using real `event_id` rejected (`401`) without poisoning `webhook_events`; subsequent legitimate webhook succeeded and unlocked `acceptOrder`.
- Live HTTP verification on port `8081`: **`20/20`** behavioral checks verified (including 5-thread HTTP race, `401`/`403`/`200` RBAC on `/payment`, and zero card/secret leakage in logs or API responses).

---

### Phase 7 (M7) — Full Suite, Integration & Live Verification Results (Executed `2026-12-24 22:28–22:33 IST`)

Command executed: `mvn test` (Apache Maven `3.9.16`, Eclipse Adoptium Java `21.0.13.1`, Spring Boot `3.4.5`). Result: **`BUILD SUCCESS` (`56.211 s`), `180/180` tests passed (`0` failures, `0` errors, `0` skipped)** across `42` test classes. Packaging (`mvn package -DskipTests`): **`BUILD SUCCESS` (`10.459 s`)**.

| Module | Test Classes | Tests Run | Result |
| --- | --- | --- | --- |
| M1–M6 Regression | `37` existing test classes | `163` | `PASS` |
| AI Support (M7) | `GroundedSupportResponderTest` (5), `OpenAiCompatibleLlmClientTest` (4), `SupportServiceTest` (4), `SupportSecurityWebMvcTest` (3), `SupportIntegrationTest` (1 — real PG + Redis) | `17` | `PASS` |
| **Total** | **42 test classes** | **180** | **`0` fail / `0` err / `0` skip** |

**M7 Security, Grounding & Live HTTP Checks Verified on Port `8081` (`32/32` passed):**
- `401` unauthenticated, `400` missing `orderId` / blank question / `>500`-char question / malformed JSON, `404` missing order, `403` `RESTAURANT` / `RIDER` / non-owning `CUSTOMER`.
- `200` grounded answers (`grounded: true`, `responseMode: "grounded-fallback"`) for status, delay (`Payment is still PENDING`), honest unavailable ETA/location, payment total (`500.00`), chronological history, cancellation status, unsupported question fallback, and prompt-injection blocking.
- Verified privacy on raw JSON (no `customerId`, `changedByUserId`, email, password hash, or delivery street address).
- Verified `ADMIN` access (`200`) and live M6 signed webhook transition (`PENDING -> SUCCEEDED`) reflected immediately in subsequent `POST /api/support/ask` responses.
- Confirmed Flyway `V1`–`V4` intact (`1:t,2:t,3:t,4:t`).

---

### Phase 8 — Final Test Suite & Docker Deployment Verification (Inspected `2026-12-24 23:05 IST`)

**Surefire XML report totals (JDK `21.0.13.1`, Maven `3.9.16`):** **`182/182` tests passed across `43` test classes** (`0` failures, `0` errors, `0` skipped).

| Suite / Delta | Test Classes | Tests Run | Result |
| --- | --- | --- | --- |
| M1–M7 Suite (Phase 7 baseline) | `42` existing test classes | `180` | `PASS` |
| Phase 8 (`com.tomato.config.ProductionSecurityValidatorTest`) | `1` new test class | `2` | `PASS` (`2026-12-24 22:48:54`) |
| **Final Total** | **43 test classes** | **182** | **`0` fail / `0` err / `0` skip** |

**Live Docker & Infrastructure Checks Verified (`2026-12-24`):**
- `docker compose config --quiet` -> exited `0` (valid).
- Image `tomato-food-delivery-app:latest` (`2f140ddb141b`, `428MB`) built successfully at `22:56:31 +0530 IST`.
- `tomato-app` (`healthy`, non-root user `tomato`, `RestartCount=0`, mapped `0.0.0.0:8081->8080/tcp` and `[::]:8081->8080/tcp`).
- `tomato-postgres` (`postgres:16-alpine`, `healthy`, `pg_isready` accepting connections) and `tomato-redis` (`redis:7-alpine`, `healthy`, `redis-cli ping` -> `PONG`).
- `GET http://localhost:8081/api/health` -> **`HTTP 200`** (`status: "UP"`, `postgresql: "UP"`, `redis: "UP"`).
- `GET http://localhost:8081/actuator/health` -> **`HTTP 200`** (`status: "UP"`, `db: UP` PostgreSQL, `redis: UP` `7.4.12`, `diskSpace: UP`, `ping: UP`, `ssl: UP`).
- Flyway `V1`–`V4` applied and validated (`1:t, 2:t, 3:t, 4:t`; schema up to date).
- Port `8080` (`Tomcat10`, PID `6004`) untouched.

> **Verification Scope Note:** `ProductionSecurityValidator` was verified via unit tests (`2/2`). A separate live `SPRING_PROFILES_ACTIVE=prod` container startup-failure test was not performed in this pass.

