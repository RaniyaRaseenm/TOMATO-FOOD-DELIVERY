# 00 — Project Overview: TOMATO

> **Status:** **Phases 0–8 (M1 + Catalog, M2, M3, M4, M5, M6, M7: Grounded AI Customer Support, & Phase 8: Docker & Production Polish) COMPLETE & VERIFIED** — Final Maven test suite: **`182/182` passed across `43` test classes** (`0` failures, `0` errors, `0` skipped), Docker image `tomato-food-delivery-app:latest` (`2f140ddb141b`) built and running healthy as `tomato-app` on host port `8081` alongside healthy `tomato-postgres` and `tomato-redis`, `GET /api/health` and `GET /actuator/health` returning `HTTP 200 UP`, Flyway `V1`–`V4` applied and validated (`1:t, 2:t, 3:t, 4:t`), and live HTTP/SSE/DB/Redis assertions passed on port `8081` (`29` M1, `36` M2 + 5-thread burst, `43` M3, `33` M4 + 5-request HTTP accept race, `27` M5 SSE/PubSub, `20` M6 signed webhooks + 5-thread HTTP race, `32` M7 grounded AI support + webhook handoff) *(local `Tomcat10` occupies `8080`, left untouched)*.

## 1. What Is TOMATO?

Imagine ordering food on **Swiggy** or **Zomato**.

Once a restaurant receives your order and finishes cooking the food, the delivery system has to do six things automatically and reliably:

1. Find the **nearest available** delivery rider.
2. Assign the order to that rider.
3. Make sure **no other rider** can accept the same order at the same time.
4. Track the rider's GPS location (**target-scale design assumption: every 5 seconds**; the current React/Capacitor frontend sends opt-in Auto GPS pings every **20 seconds**).
5. Show the customer the rider's **real-time location** without refreshing the page.
6. Calculate and **continuously update the estimated delivery time (ETA)**.

**Scale stated in the assignment PDF (p. 1):** Tomato is designed around handling **50,000 orders per day in one city**.

> **Why this is not just a simple CRUD app:** A basic CRUD app only creates, reads, updates, and deletes rows in a database. Tomato also requires **concurrency control** (two riders tapping Accept at the exact same millisecond), **asynchronous/distributed processing** (dispatching offers and timing them out in the background), **real-time communication** (pushing live coordinates to customers), and **security/integrity** (JWT roles, signed payment webhooks, grounded AI answers).

### Quick Scale Intuition (Illustrative Estimate — Not PDF Facts)

To help beginners visualize "50,000 orders/day":
- **Average orders/second:** `50,000 ÷ 86,400 seconds ≈ 0.58 orders/sec`.
- **Peak dinner rush (illustrative guess):** Real food delivery orders cluster around lunch/dinner, so peak load could easily be **5–10× higher** (~3–6+ orders/sec, with bursts higher).
- **Rider location pings (illustrative guess):** If 500 active riders each send a GPS ping every 5 seconds, that is **100 location writes/sec** (`500 ÷ 5`). With 1,000 active riders, that is **200 writes/sec** — which is why we use **Redis GEO** instead of writing every 5-second ping straight to PostgreSQL.

---

## 2. Official Example Scenario (From PDF p. 8)

- **Order ID:** `101`
- **Restaurant:** `ABC Restaurant`
- **Food status:** `READY`
- **Customer location:** `5 km` from the restaurant

Nearby riders:

| Rider | Distance from Restaurant | Availability | Expected Dispatch Decision |
| --- | --- | --- | --- |
| Rider C | `0.5 km` | Busy | **Skip** (not available) |
| Rider A | `1 km` | Available | **Offer #1** (nearest available rider; gets 30 seconds to accept) |
| Rider B | `2 km` | Available | **Offer #2** (only offered if Rider A rejects or does not accept within 30 seconds) |

---

## 3. Mandatory Modules Checklist (M1–M7)

Extracted directly from PDF pages 3–6:

| Module | Name | Priority (PDF) | Status | Key Individual Requirements |
| --- | --- | --- | --- | --- |
| **M1** | JWT authentication and roles | High | `[x] Verified` | Four roles (`CUSTOMER`, `RESTAURANT`, `RIDER`, `ADMIN`); Spring Security + JWT; BCrypt hashing; blocked `ADMIN` self-register; auto-provisioned `Rider` row; ownership helper (`SecurityUtils.assertOwnerOrAdmin`) + restaurant/menu ownership checks; verified by `54/54` Maven tests and `29` live HTTP assertions on port `8081`. |
| **M2** | Order state machine and idempotency | Critical | `[x] Verified` | Legal transitions `PLACED -> ACCEPTED -> READY -> PICKED_UP -> DELIVERED`; rejects illegal jumps (`409`); approved transactional cancellation rules; server-side `BigDecimal` total calculation; payment-before-accept gate (`ORDER_REQUIRE_PAYMENT_BEFORE_ACCEPT=true`); PostgreSQL-backed per-user/endpoint `Idempotency-Key` with 5-thread concurrent burst verified (`74/74` tests, `36` live HTTP assertions). |
| **M3** | Rider location management | Critical | `[x] Verified` | JWT-resolved 5s location pings (`POST /api/riders/location`), availability toggle (`PATCH /api/riders/availability`), profile (`GET /api/riders/me`), admin nearby lookup (`GET /api/riders/nearby`); Redis GEO `(lng, lat)` + `riders:last_ping` ZSET + 60s heartbeat TTL + DB fallback offline detection & reconnect; finite coordinate validation; transactional DB/Redis consistency (`100/100` tests, `43` live assertions). |
| **M4** | Automatic rider dispatch | Critical | `[x] Verified` | Durable PostgreSQL `dispatch_jobs` (`V3`) + Redis Streams (`dispatch:stream`); nearest eligible rider selection (skip busy/offline/stale/full/excluded); 30s offer timeout + rejection/expiry fallback; radius expansion & retry backoff; 3-layer concurrency defense (`orders -> offers -> riders` pessimistic lock, atomic conditional SQL, partial unique indexes); capacity decrement on `DELIVERED`/`CANCELLED` (`122/122` tests, `33` live assertions). |
| **M5** | Real-time tracking and ETA | High | `[x] Verified` | `GET /api/orders/{id}/track` SSE stream + `GET /api/orders/{id}/track/snapshot` JSON; owning `CUSTOMER` & `ADMIN` only; Redis Pub/Sub (`order:tracking:<id>`) with local fallback; per-key atomic `SseEmitterRegistry` (no global locks); Haversine ETA with honest `null` on offline/missing coords; SSE `401`/`403`/`404` JSON fix (`148/148` tests, `27` live assertions). |
| **M6** | Payment webhook verification | High | `[x] Verified` | `POST /api/payments/webhook` with raw-body constant-time HMAC-SHA256 + `±300s` replay window + fail-closed secret; forged events never inserted into `webhook_events`; idempotent `200 OK` on duplicate `event_id`; `V4` partial unique index `ux_payments_one_succeeded_per_order`; late `FAILED`/`PENDING` never downgrade `SUCCEEDED`; `GET /api/orders/{id}/payment` RBAC (`163/163` tests, `20` live checks). |
| **M7** | AI-powered customer support | High | `[x] Verified` | Mandatory endpoint `POST /api/support/ask`; ownership-first RBAC (owning `CUSTOMER`, `ADMIN`); privacy-safe `SupportFactsResponse` built from live PostgreSQL + M5 tracking/Redis; deterministic `GroundedSupportResponder` (status, location, ETA, delays, payment, cancellation, history, safe fallback); optional Java 21 `OpenAiCompatibleLlmClient` with timeouts, output validation & fallback; prompt-injection blocking (`17` M7 tests, `32` live assertions; final suite `182/182` across `43` classes). |

---

## 4. Marking Distribution (From PDF p. 9)

Total: **100 base marks + 30 bonus points** *(note: exact criteria for the `+30` bonus points are **not** listed in the attached PDF — we do not claim any unverified bonus criteria)*.

> **Important Note on Marks Mapping:** In the bar chart screenshot on page 9, the first two category labels are truncated (`"API and"` and `"State and"`), and the PDF does not explicitly map every individual module to a bar. The table below is an **estimate** inferred from the chart bar heights (y-axis: 0, 6, 12, 18, 24) and the PDF's own note that Dispatch + State + Tracking = 50 marks:

| Evaluation Category (PDF Label) | Likely Full Scope | Estimated Marks | Related Module(s) |
| --- | --- | --- | --- |
| **Dispatch** | Automatic rider dispatch & concurrency | **20** | M4 |
| **State and** *(label truncated)* | Order state machine & idempotency | **15** | M2 |
| **Tracking** | Real-time tracking & ETA | **15** | M5 |
| **API and** *(label truncated)* | REST APIs, authentication & roles | **10** | M1 + Core API |
| **Location** | Rider location & offline detection | **10** | M3 |
| **Payment** | Signed webhook & replay/idempotency | **10** | M6 |
| **AI support** | Grounded AI customer support | **10** | M7 |
| **Engineering** | Tests, Docker, code quality, docs | **10** | Cross-cutting |
| **Total Base Marks** | | **100** | *(50 marks in Dispatch + State + Tracking alone!)* |
| **Bonus Points** | *(Criteria not specified in PDF)* | **+30** | TBD |

---

## 5. Module Dependency Map

Some modules must be built before others because they depend on shared models, security, or events.

```mermaid
flowchart LR
    M1["M1: Auth & Roles"] --> M2["M2: Order State Machine"]
    M1 --> M3["M3: Rider Location"]
    M1 --> M6["M6: Payment Webhook"]
    M1 --> M5["M5: Live Tracking"]
    M1 --> M7["M7: AI Support"]

    M2 --> M6
    M6 -.->|"Marks payment paid before ACCEPTED"| M2

    M2 -->|"Order READY event via Redis Streams"| M4["M4: Automatic Dispatch"]
    M3 -->|"Nearest available riders (Redis GEO)"| M4

    M2 --> M5
    M3 --> M5
    M4 --> M5

    M2 --> M7
    M3 --> M7
    M4 --> M7
    M5 --> M7
```

**Why this matters:**
- **M1** comes first because almost every endpoint needs to know *who* is calling and *what role* they have.
- **M2** and **M3** are independent of each other after M1 — both are foundational for M4.
- **M4** depends on **both M2** (the `READY` order transition triggers dispatch) **and M3** (finding the nearest online, available rider).
- **M5** combines order status (M2), dispatch assignment (M4), and live rider GPS coordinates (M3) to stream updates and ETA.
- **M6** enforces that an order can only move to `ACCEPTED` after verified payment (links directly into M2).
- **M7** reads live data from M2, M3, M4, and M5 so the AI answers only with real facts.

---

## 6. Phased Implementation Roadmap (Prioritizing Highest Marks)

| Phase | Focus | Marks Covered | Goal / Exit Criteria |
| --- | --- | --- | --- |
| **Phase 0** | Project Setup & Infrastructure | Foundation (Engineering) | Spring Boot 3 + Java 21 project, Docker Compose for PostgreSQL & Redis, DB schema migration setup (e.g., Flyway), base error handling. |
| **Phase 1** | **M1: Auth & Roles** + Core Entities | 10 marks (`API and`) | Register/login, JWT issuance & validation, 4 roles enforced, ownership helper rules, seed restaurants & menu items. |
| **Phase 2** | **M2: Order State Machine & Idempotency** | **15 marks** (`State and`) | Create order with `Idempotency-Key`, full state transition validator, cancellation rules, `order_status_history` audit table. *(Together with Phase 1 enables orders end-to-end.)* |
| **Phase 3** | **M3: Rider Location Management** | 10 marks (`Location`) | Location ping endpoint (backend accepts any interval; current frontend Auto GPS is opt-in every 20s), Redis GEO indexing, nearest available rider query, 60-second heartbeat TTL + offline detection job. |
| **Phase 4** | **M4: Automatic Dispatch (Highest Value!)** | **20 marks** (`Dispatch`) | Redis Streams producer on `READY`, async consumer worker, 30s offer expiry + retry next nearest rider, atomic DB conditional update + locking for double-accept race condition, carrying capacity enforcement. |
| **Phase 5** | **M5: Real-Time Tracking & ETA** | **15 marks** (`Tracking`) | `GET /api/orders/{id}/track` SSE stream, Redis Pub/Sub fan-out, live push on status/location/assignment changes, Haversine-based dynamic ETA calculation. |
| **Phase 6** | **M6: Payment Webhook Verification** | 10 marks (`Payment`) | Signed webhook endpoint, constant-time HMAC-SHA256 verification, replay window + unique event ID check, idempotent payment processing, gate `PLACED -> ACCEPTED` on confirmed payment. |
| **Phase 7** | **M7: AI Customer Support** | 10 marks (`AI support`) | `POST /api/support/ask`, ownership check, grounded backend context retrieval (status, ETA, history, late reason), zero-hallucination guardrails (LLM + deterministic fallback). |
| **Phase 8** | Testing, Concurrency Stress & Docker Polish *(Complete)* | 10 marks (`Engineering`) | Maven Wrapper (`3.9.16`), `application-prod.yml` + `ProductionSecurityValidator` (`2/2` unit tests), final suite `182/182` across `43` classes, full Docker Compose stack (`tomato-app`, `tomato-postgres`, `tomato-redis`) healthy on port `8081`, final docs updated. |

> **Why top priority is Phase 2, 4, and 5:** Dispatch (20) + State Machine (15) + Tracking (15) = **50 of the 100 base marks**, matching the PDF's explicit recommendation on page 9.

---

## 7. Approved Technical Decisions

Confirmed by the project owner before starting Phase 0:

1. **Build tool:** Maven (`pom.xml`).
2. **Real-time tracking (M5):** SSE using Spring `SseEmitter` on `GET /api/orders/{id}/track`.
3. **Database migrations:** Flyway (`src/main/resources/db/migration/`).
4. **Rider carrying capacity (M4):** Default `2` active orders per rider, configurable via `tomato.rider.max-capacity-default` (`RIDER_MAX_CAPACITY_DEFAULT`).
5. **Cancellation rules (M2):** Transactional cancellation — `PLACED -> CANCELLED` (Customer/Restaurant/Admin), `ACCEPTED -> CANCELLED` (Restaurant/Admin), `READY -> CANCELLED` (Restaurant/Admin). Active offers and rider assignments are safely released inside the transaction; cancellation after `PICKED_UP` and `DELIVERED` is blocked.
6. **Payment webhook replay protection (M6):** Configurable `300`-second timestamp window (`tomato.payment.webhook-max-age-seconds`) + HMAC-SHA256 verification. Reject forged and expired requests. For duplicate, already-processed event IDs, return **HTTP `200`** without processing the event again.
7. **AI support (M7):** Pluggable LLM provider configured through environment variables, with a deterministic backend-grounded fallback when no API key is configured.
8. **Bonus (+30 points):** Not specified in the PDF; no unverified bonus criteria are claimed.

---

## 8. Phase 0 Implementation & Verification Log

| Item | File(s) | Status | Verified Result |
| --- | --- | --- | --- |
| Maven + Java 21 + Spring Boot 3.4.5 | `pom.xml`, `TomatoApplication.java` | `[x] Verified` | `mvn -B clean package` -> `BUILD SUCCESS` (`48.791 s`), Java `21.0.13.1`, Maven `3.10.3` |
| Typed config & env template | `application.yml`, `TomatoProperties.java`, `.env.example`, `.gitignore` | `[x] Verified` | `TomatoPropertiesTest` passed (`1/1`) |
| Global exception handling | `ApiException.java`, `ResourceNotFoundException.java`, `ConflictException.java`, `ApiErrorResponse.java`, `GlobalExceptionHandler.java` | `[x] Verified` | `GlobalExceptionHandlerTest` passed (`3/3`) |
| Baseline security & health endpoint | `SecurityConfig.java`, `HealthResponse.java`, `HealthCheckController.java` | `[x] Verified` | `HealthCheckControllerTest` (`3/3`) & `HealthEndpointSecurityTest` (`2/2`) passed |
| Flyway initial schema (11 tables) | `src/main/resources/db/migration/V1__initial_schema.sql` | `[x] Verified` | Applied cleanly to PostgreSQL `16.16` in `0.341 s`; `flyway_schema_history` shows `v1` `success=t`; 11 app tables + `flyway_schema_history` (12 total). Second boot confirmed `"Schema public is up to date."` |
| Docker Compose & Dockerfile | `docker-compose.yml`, `Dockerfile` | `[x] Verified (DB + Redis)` | `docker compose up -d postgres redis --wait` brought both containers up `(healthy)` (`tomato-postgres`, `tomato-redis`). *Note: full `app` container build can be run anytime.* |
| Live PostgreSQL + Redis connectivity | Ports `5432`, `6379` | `[x] Verified` | `pg_isready`: accepting connections; `SELECT 1`: `1`; `redis-cli ping`: `PONG`; `/api/health` & `/actuator/health`: `HTTP 200 UP` *(tested on `--server.port=8081` because unrelated local `Tomcat10` PID `6004` occupies `8080`)* |
| Module package placeholders | `auth/`, `restaurant/`, `order/`, `rider/`, `dispatch/`, `tracking/`, `payment/`, `support/` | `[x] Created` | `auth/`, `restaurant/`, and partial `rider/` implemented in Phase 1; `order/`, `dispatch/`, `tracking/`, `payment/`, `support/` remain empty `package-info.java` markers (Phases 2–7 not started). |

---

## 9. Phase 1 (M1 + Catalog) Implementation & Verification Log

| Item | File(s) | Status | Verified Result |
| --- | --- | --- | --- |
| Spring Security + JWT (HS256) | `SecurityConfig.java`, `JwtService.java`, `JwtAuthenticationFilter.java`, `TomatoUserDetails.java`, `RestAuthenticationEntryPoint.java`, `RestAccessDeniedHandler.java`, `SecurityUtils.java` | `[x] Verified` | Stateless JWT auth; JSON `401`/`403` responses; `JwtServiceTest` (`5/5`), `HealthEndpointSecurityTest` (`2/2`) |
| Auth, Admin & Rider Auto-Provision | `User.java`, `UserRole.java`, `UserRepository.java`, `AuthService.java`, `AuthController.java`, `AdminController.java`, `AdminBootstrapRunner.java`, `Rider.java`, `RiderAvailabilityStatus.java`, `RiderRepository.java` | `[x] Verified` | Blocks `ADMIN` self-register (`403`); duplicate email (`409`); auto-creates `riders` row (`OFFLINE,2,0`); `AuthServiceTest` (`9/9`), `AdminBootstrapRunnerTest` (`3/3`), `AuthSecurityWebMvcTest` (`11/11`) |
| Restaurant & Menu Catalog + Ownership | `Restaurant.java`, `MenuItem.java`, `RestaurantRepository.java`, `MenuItemRepository.java`, `RestaurantService.java`, `RestaurantController.java`, `RestaurantRequest.java` (lat/lng `@NotNull`), `SampleDataSeeder.java` | `[x] Verified` | Role checks (`RESTAURANT`/`ADMIN`) + ownership checks (`403` cross-owner); `GlobalExceptionHandler` handles invalid UUID (`400`); seeds `ABC Restaurant` (4 items) & `Spice Route Kitchen` (3 items); `RestaurantServiceTest` (`8/8`), `RestaurantSecurityWebMvcTest` (`6/6`), `SampleDataSeederTest` (`3/3`) |
| Full Maven Build & Suite | `pom.xml`, `src/test/**` | `[x] Verified` | `mvn -B clean package` -> `BUILD SUCCESS` (`32.105 s`), `54/54` tests passed (`0` failures, `0` errors) |
| Live HTTP Verification (Port `8081`) | Packaged JAR + Docker PostgreSQL `16.16` + Redis `7.4.12` | `[x] Verified` | `29` live HTTP assertions + PostgreSQL `riders` auto-provision check all passed; Hibernate `ddl-auto: validate` & Flyway v1 check passed; smoke-test rows cleaned up |
| Env Template | `.env.example`, `application.yml` | `[x] Verified` | Added `ADMIN_BOOTSTRAP_*`, `TOMATO_SEED_ENABLED`, and `SEED_DEMO_OWNER_PASSWORD` |

---

## 10. Phase 2 (M2: Order State Machine & Idempotency) Implementation & Verification Log

| Item | File(s) | Status | Verified Result |
| --- | --- | --- | --- |
| Flyway `V2` migration | `src/main/resources/db/migration/V2__scope_idempotency_key_uniqueness.sql` | `[x] Verified` | Replaced global `idempotency_key` unique constraint with `UNIQUE (user_id, endpoint, idempotency_key)`; `flyway_schema_history` shows `1:true, 2:true` (`0.052 s`) |
| Order Entities & Repos | `Order.java`, `OrderItem.java`, `OrderStatusHistory.java`, `OrderStatus.java`, `PaymentStatus.java`, `OrderRepository.java`, `OrderItemRepository.java`, `OrderStatusHistoryRepository.java`, `OrderStatusChangedEvent.java` | `[x] Verified` | Passed Hibernate `ddl-auto: validate` against PostgreSQL `16.16`; 7 JPA repositories scanned cleanly |
| State Machine & Idempotency | `OrderStateMachine.java`, `IdempotencyService.java`, `OrderService.java`, `OrderController.java`, `dto/*`, `GlobalExceptionHandler.java` (optimistic lock -> `409`) | `[x] Verified` | `OrderStateMachineTest` (`3/3`), `IdempotencyServiceTest` (`4/4`), `OrderServiceTest` (`8/8`), `OrderSecurityWebMvcTest` (`5/5`) |
| Full Maven Build & Suite | `pom.xml`, `src/test/**` | `[x] Verified` | `mvn -B clean package` -> `BUILD SUCCESS` (`31.853 s`), `74/74` tests passed (`0` failures, `0` errors) |
| Live HTTP + Concurrency (Port `8081`) | Packaged JAR + PostgreSQL `16.16` + Redis `7.4.12` | `[x] Verified` | `36` live HTTP assertions passed; tampered price ignored (`658.00`); V2 cross-user key isolation verified; 5-thread concurrent burst returned 5× HTTP `201` with 1 order row; full `PLACED->ACCEPTED->READY->PICKED_UP->DELIVERED` history verified; smoke-test rows cleaned up |
| Env Config | `.env.example`, `application.yml` | `[x] Verified` | Added `ORDER_REQUIRE_PAYMENT_BEFORE_ACCEPT=true` and `ORDER_IDEMPOTENCY_TTL_HOURS=24` |

---

## 11. Phase 3 (M3: Rider Location Management) Implementation & Verification Log

| Item | File(s) | Status | Verified Result |
| --- | --- | --- | --- |
| Redis GEO & Heartbeat Store | `RiderLocationRedisRepository.java`, `ServiceUnavailableException.java` | `[x] Verified` | Cleaned redundant catch block; consistent `503 ServiceUnavailableException` wrapping across all 5 methods; `riders:geo` `(lng, lat)`, `riders:last_ping` ZSET, `rider:heartbeat:<id>` (`60s` TTL) |
| DTOs, Service & Controller | `dto/*`, `RiderService.java`, `RiderController.java`, `package-info.java` | `[x] Verified` | JWT-scoped `POST /location`, `PATCH /availability`, `GET /me`, admin-only `GET /nearby`; rejects `NaN`/`Infinity`/out-of-range (`400`); `saveAndFlush` before Redis write with tx rollback on Redis `503`; over-fetch nearby filtering |
| Offline Detection & Reconnect | `RiderOfflineService.java`, `RiderOfflineDetectionJob.java`, `application.yml` | `[x] Verified` | Separate transactional per-rider helper + `@Scheduled` sweep scanning Redis ZSET & PostgreSQL fallback; skips reconnected riders; preserves `lastLat`/`lastLng`/`lastPingAt`/`activeOrderCount` |
| Full Maven Build & Suite | `src/test/java/com/tomato/rider/*` | `[x] Verified` | `mvn -o -B clean package` (JDK 21) -> `BUILD SUCCESS` (`31.881 s`), **`100/100`** tests passed (`74` M1/M2 + `26` M3 incl. live Redis integration test) |
| Live HTTP + DB + Redis (Port `8081`) | Packaged JAR + PostgreSQL `16.16` + Redis `7` | `[x] Verified` | **`43/43`** live assertions passed: `401`/`403`/`400` matrices, `GEOPOS` `(77.598, 12.975)`, heartbeat TTL `59s`, PDF Rider A/B/C skip-busy check (`0.528 km`), manual offline, >60s silent offline sweep, and reconnect; smoke rows/keys cleaned up |

---

## 12. Phase 4 (M4: Automatic Rider Dispatch) Implementation & Verification Log

| Item | File(s) | Status | Verified Result |
| --- | --- | --- | --- |
| Flyway `V3` migration | `src/main/resources/db/migration/V3__dispatch_tracking.sql` | `[x] Verified` | Added `dispatch_jobs` table, `ux_dispatch_offers_one_pending_per_order`, and lookup indexes; `flyway_schema_history`: `1:true,2:true,3:true` |
| Entities, Repos & Capacity Hooks | `DispatchOffer.java`, `DispatchJob.java`, `DispatchOfferRepository.java`, `DispatchJobRepository.java`, `OrderRepository.java`, `RiderRepository.java`, `Rider.java`, `OrderService.java` | `[x] Verified` | Scalar pre-lock projections avoid Hibernate L1 stale `@Version`; canonical `orders -> offers -> riders` locks; atomic conditional SQL updates; capacity released on `DELIVERED`/`CANCELLED` |
| Engine, Stream, Listener, Recovery & API | `DispatchEngine.java`, `DispatchOfferService.java`, `DispatchStreamService.java`, `DispatchOrderEventListener.java`, `DispatchRecoveryJob.java`, `DispatchController.java`, `dto/*` | `[x] Verified` | Payment gate enforced; Redis Streams fast-path + PostgreSQL durable recovery; rejection/expiry fallback with radius expansion; `GET /api/riders/offers`, `GET /api/offers/{id}`, `POST /accept`, `POST /reject`, `GET /api/orders/{id}/dispatch-offers` |
| Full Maven Build & Suite | `src/test/java/com/tomato/dispatch/*` | `[x] Verified` | `mvn -o -B clean package` (JDK 21) -> `BUILD SUCCESS` (`43.936 s`), **`122/122`** tests passed (`100` M1/M2/M3 + `22` M4 incl. 6 real PostgreSQL/Redis concurrency tests) |
| Live HTTP + Streams + Concurrency (Port `8081`) | Packaged JAR + PostgreSQL `16.16` + Redis `7` | `[x] Verified` | **`33/33`** live assertions passed: `401`/`403`, payment gate `409`, PDF Rider A/B/C skip-busy, rejection fallback, **5 concurrent HTTP accepts -> `1×200` + `4×409`**, capacity release, expiry fallback, cancellation cleanup |

---

## 13. Phase 5 (M5: Real-Time Tracking & ETA) Implementation & Verification Log

| Item | File(s) | Status | Verified Result |
| --- | --- | --- | --- |
| Tracking API & Service | `TrackingController.java`, `TrackingService.java`, `dto/*` | `[x] Verified` | Mandatory `GET /api/orders/{orderId}/track` serves SSE (`text/event-stream`); companion `GET /api/orders/{orderId}/track/snapshot` serves JSON; owning `CUSTOMER` & `ADMIN` only |
| ETA & Concurrency-Safe SSE Registry | `EtaCalculator.java`, `SseEmitterRegistry.java` | `[x] Verified` | Fixed 4 multi-catch compile errors; Haversine + configurable speed/road factor/buffer; per-key atomic `ConcurrentHashMap` transitions (`compute`, `computeIfPresent`, `remove`) with zero global locks or `synchronized` blocks; terminal `openStream` never registers |
| Event Hooks & Redis Pub/Sub | `TrackingEventListener.java`, `TrackingPubSubBridge.java`, `TrackingPubSubConfig.java`, `RiderLocationUpdatedEvent.java`, `RiderOfflineEvent.java`, `OrderRepository.java`, `RiderService.java`, `RiderOfflineService.java` | `[x] Verified` | `AFTER_COMMIT` listeners publish over `order:tracking:<orderId>` with local fallback on disabled/Redis failure; batched restaurant fetches; ETA change deduplication |
| SSE Error Handling Fix | `GlobalExceptionHandler.java` | `[x] Verified` | Clears `PRODUCIBLE_MEDIA_TYPES_ATTRIBUTE` and writes JSON directly on `Accept: text/event-stream` requests so `403`/`404` return clean JSON instead of `HttpMediaTypeNotAcceptableException` / HTTP `500` |
| Full Maven Build & Suite | `src/test/java/com/tomato/tracking/*`, `RiderServiceTest.java`, `RiderOfflineDetectionJobTest.java` | `[x] Verified` | `mvn.cmd -o -B clean package` (JDK 21) -> `BUILD SUCCESS` (`53.924 s`), **`148/148`** tests passed (`122` M1–M4 + `2` new M3 event tests + `24` M5 tests incl. real Redis Pub/Sub integration test) |
| Live HTTP + SSE + Pub/Sub (Port `8081`) | Packaged JAR + PostgreSQL `16.16` + Redis `7` | `[x] Verified` | **`27/27`** live assertions passed: `401`/`403`/`404` JSON on SSE, initial snapshot, M4 dispatch + `PICKED_UP` + `eta-updated`, `ADMIN` stream, closer GPS ETA decrease, offline `tracking-unavailable`, reconnect fresh snapshot, `DELIVERED`/`CANCELLED` terminal close, live `PSUBSCRIBE order:tracking:*` traffic |

---

## 14. Phase 6 (M6: Signed Payment Webhooks) Implementation & Verification Log

| Item | File(s) | Status | Verified Result |
| --- | --- | --- | --- |
| Flyway `V4` migration | `src/main/resources/db/migration/V4__payment_uniqueness_guard.sql` | `[x] Verified` | Added `ux_payments_one_succeeded_per_order` partial unique index (`V1`–`V3` untouched); `flyway_schema_history`: `1:true, 2:true, 3:true, 4:true` |
| Entities, Repos & DTOs | `Payment.java`, `PaymentRepository.java`, `WebhookEvent.java`, `WebhookEventStatus.java`, `WebhookEventRepository.java`, `dto/*` | `[x] Verified` | Atomic `ON CONFLICT (event_id) DO NOTHING` claim; no card details or secrets persisted |
| Verifier, Services, Controller & Hooks | `WebhookSignatureVerifier.java`, `PaymentWebhookService.java`, `PaymentService.java`, `PaymentController.java`, `SecurityConfig.java`, `Order.java` | `[x] Verified` | Constant-time raw-body HMAC-SHA256, `±300s` replay window, fail-closed secret, non-poisoning forged rejection, `PESSIMISTIC_WRITE` order lock, never downgrades `SUCCEEDED`, unlocks M2 `acceptOrder`, RBAC on `GET /api/orders/{id}/payment` |
| Full Maven Build & Suite | `src/test/java/com/tomato/payment/*` | `[x] Verified` | `mvn.cmd -o -B clean package` (JDK 21) -> `BUILD SUCCESS` (`01:02 min`), **`163/163`** tests passed (`148` M1–M5 + `15` M6 incl. real PG concurrency tests) |
| Live HTTP + Race Verification (Port `8081`) | Packaged JAR + PostgreSQL `16.16` + Redis `7` | `[x] Verified` | **`20/20`** live checks verified: `409` pre-payment gate, `401` missing/forged/tampered/expired, `400` amount mismatch, **5 concurrent identical webhooks -> `5×200` (`1` new, `4` dup)**, late `FAILED` ignored, `200 ACCEPTED` unlocked, `401`/`403`/`200` RBAC on `/payment`, zero secrets/cards in logs/responses |

---

## 15. Phase 8 (Docker, Production Guard & Final Polish) Verification Log

| Item | File(s) / Target | Status | Verified Result |
| --- | --- | --- | --- |
| Maven Wrapper & env template | `mvnw`, `mvnw.cmd`, `.mvn/wrapper/maven-wrapper.properties`, `.env.example` | `[x] Verified` | Wrapper `3.3.4` pinned to Apache Maven `3.9.16`; safe `.env.example` template present (no real secrets committed) |
| Production profile & secret guard | `application-prod.yml`, `ProductionSecurityValidator.java`, `ProductionSecurityValidatorTest.java` | `[x] Verified (unit tests)` | `ProductionSecurityValidatorTest` passed (`2/2`); live `prod`-profile container startup test was not performed in this pass |
| Final Maven test suite | `target/surefire-reports/TEST-*.xml` | `[x] Verified` | **`182/182` tests passed across `43` test classes** (`0` failures, `0` errors, `0` skipped) |
| Docker Compose validation & image | `docker-compose.yml`, `Dockerfile` | `[x] Verified` | `docker compose config --quiet` exited `0`; `tomato-food-delivery-app:latest` (`2f140ddb141b`, `428MB`) built `2026-12-24 22:56:31 +0530 IST` |
| Live container deployment | `tomato-app`, `tomato-postgres`, `tomato-redis` | `[x] Verified` | All three containers `healthy`; `tomato-app` runs as non-root user `tomato`, `RestartCount=0`, port `0.0.0.0:8081->8080/tcp` & `[::]:8081->8080/tcp`; port `8080` (`Tomcat10`) untouched |
| Health endpoints | `GET /api/health`, `GET /actuator/health` | `[x] Verified` | Both returned **`HTTP 200`** on `http://localhost:8081` (`postgresql`/`db`: `UP`, `redis 7.4.12`: `UP`, `diskSpace`/`ping`/`ssl`: `UP`) |
| Flyway migrations | `flyway_schema_history` | `[x] Verified` | `V1`–`V4` applied and validated (`1:t, 2:t, 3:t, 4:t`); app startup confirmed schema up to date |
| Final documentation sync | `README.md`, `00_Project_Overview.md`, `12_Testing_and_Concurrency.md`, `13_Deployment_Guide.md` | `[x] Verified` | Updated with final `182/182` (`43` classes) test results and live Docker deployment status |

