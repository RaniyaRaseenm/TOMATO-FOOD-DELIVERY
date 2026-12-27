# 14 — Interview Preparation Guide

> **Status:** **Complete & Updated for M1–M7** — aligned with implemented classes, verified `facts` JSON schema, M6 idempotent webhook rules, and live test results.

This guide helps you explain **TOMATO** clearly and confidently in a technical interview — even as a beginner.

---

## 1. The 60-Second Project Pitch (Memorize the Flow!)

> "I built **Tomato**, a real-time food delivery backend modeled after Swiggy and Zomato, using **Java 21, Spring Boot 3, PostgreSQL, Redis, Redis Streams, SSE, Spring Security + JWT, JUnit 5/Mockito, and Docker**.
>
> The interesting part isn't basic CRUD — it's handling **concurrency, real-time tracking, and transaction safety** at a target scale of **50,000 orders per day in one city**:
> - Riders ping GPS (opt-in every 20 seconds in the current frontend; 5s target-scale assumption) into **Redis GEO** (with a 60-second heartbeat to mark silent riders offline).
> - When a restaurant marks an order `READY`, it publishes asynchronously to **Redis Streams** so the HTTP call doesn't block.
> - A background **Dispatch Worker** finds the nearest available rider, sends a 30-second offer, and moves to the next rider on reject or timeout.
> - To prevent **two riders from accepting the same order simultaneously**, I use PostgreSQL transactions, row locking, conditional SQL updates, and a partial unique index — plus an atomic capacity check so riders never exceed carrying capacity.
> - Customers track live location, status, and ETA through **`GET /api/orders/{id}/track`** using **SSE + Redis Pub/Sub** without refreshing.
> - Payments are verified using **HMAC-SHA256**, replay protection, and idempotency before an order can be accepted.
> - And **`POST /api/support/ask`** answers questions strictly from verified backend facts so the AI never hallucinates."

---

## 2. Frequently Asked Questions & Simple Interview-Ready Answers

### Q1: Why did you use BOTH PostgreSQL and Redis?
**Simple answer:** Each one solves a different problem. **PostgreSQL** lives on disk and guarantees ACID transactions, locks, and permanent history — perfect for orders, payments, and preventing double-assignment. **Redis** lives in RAM and is ultra-fast — perfect for frequent rider GPS updates (`GEO`, opt-in every 20s in the current frontend), 60-second heartbeats (`TTL`), async queues (`Streams`), and live tracking fan-out (`Pub/Sub`). Writing every GPS ping straight to PostgreSQL would generate millions of noisy rows per day at scale.

### Q2: What happens if two riders tap "Accept" on the same order at the exact same millisecond?
**Simple answer:** If you just checked `if (order.getRider() == null)` in Java, both threads could pass the check and overwrite each other (**race condition**). And Java `synchronized` wouldn't help across multiple server instances. So I solve it inside **PostgreSQL**: inside one transaction, I lock the rows (`SELECT ... FOR UPDATE`), run **conditional updates** (`WHERE status = 'PENDING' AND expires_at > NOW()` on the offer, `WHERE status = 'READY' AND assigned_rider_id IS NULL` on the order, and `WHERE active_order_count < max_capacity` on the rider), and back it up with a **partial unique index** allowing at most one `ACCEPTED` offer per order. Exactly one rider succeeds (`200 OK`) and the other gets `409 Conflict`.

### Q3: How do you make sure a rider doesn't exceed their carrying capacity?
**Simple answer:** Inside the same atomic accept transaction, I increment `active_order_count` **only if** `active_order_count < max_capacity`, backed by a PostgreSQL `CHECK (active_order_count <= max_capacity)` constraint. When the order is `DELIVERED` (or cancelled after assignment), the count decrements safely.

### Q4: How do you detect riders who stopped sending GPS pings for 60 seconds?
**Simple answer:** Redis GEO is a Sorted Set internally and doesn't support per-member TTLs. So on every GPS ping (opt-in every 20s in the current frontend) I update: (1) `riders:geo` for radius search, (2) a `rider:heartbeat:{id}` key with a 60-second TTL, and (3) a `riders:last_ping` Sorted Set scored by epoch timestamp. A scheduled job queries `ZRANGEBYSCORE` for timestamps older than 60 seconds, removes those riders from `riders:geo`, and marks them `OFFLINE` in PostgreSQL.

### Q5: Why use Redis Streams instead of just calling dispatch directly when the restaurant marks `READY`?
**Simple answer:** Dispatch involves searching riders, creating offers, waiting 30 seconds, and retrying. Doing that synchronously inside the restaurant's HTTP call would freeze their tablet and waste threads. Redis Streams decouple the event: the restaurant gets `200 OK` immediately, while a background worker group processes and acknowledges (`XACK`) dispatch jobs safely.

### Q6: Why did you choose SSE over WebSocket for `GET /api/orders/:id/track`?
**Simple answer:** Order tracking is **one-way** (server pushes updates to customer), and the assignment specifies `GET /api/orders/:id/track`, which is a standard HTTP `GET`. SSE (`SseEmitter`) fits that natively, works with regular HTTP proxies/tools like `curl`, and supports automatic reconnect. Paired with **Redis Pub/Sub**, it even scales across multiple app instances.

### Q7: How do you stop forged and replayed payment webhooks?
**Simple answer:** Three checks: (1) **HMAC-SHA256 signature verification** over `timestamp + "." + rawBody` using a shared secret and constant-time comparison (`MessageDigest.isEqual`) — catches forged/modified requests; (2) **Timestamp replay window** (e.g., reject anything older than 5 minutes); (3) **Unique `event_id` and `provider_payment_id` constraints** in PostgreSQL — guarantees even immediate duplicates are processed at most once.

### Q8: How do you guarantee the AI support endpoint never invents an order status or ETA?
**Simple answer:** The backend checks ownership first, fetches the **real** order status, history, dispatch offers, payment status, live rider GPS, and ETA, and passes **only those facts** to the AI with strict instructions not to guess anything missing. We also return the exact `facts` JSON (plus `grounded`, `responseMode`, `questionIntent`) and use the deterministic `GroundedSupportResponder` fallback whenever no LLM key is configured, an injection is detected, or LLM output fails validation.

### Q9: What does idempotency mean in M2, and why is it needed?
**Simple answer:** Mobile networks drop responses. If a customer retries `POST /api/orders` after a timeout, idempotency ensures the server recognizes the same `Idempotency-Key` header and returns the **original created order** instead of creating a duplicate order!

### Q10: How does this handle 50,000 orders/day — and what would break first at 10× scale (500,000/day)?
**Simple answer:** 50,000 orders/day averages ~0.58 orders/sec (~5–10/sec at dinner peak), which a single Spring Boot + PostgreSQL + Redis setup handles comfortably. At 10× scale, the first bottlenecks would be:
- Single PostgreSQL write leader -> add read replicas, optimize indexes, partition `order_status_history`.
- Single Redis node -> Redis Sentinel/Cluster; shard GEO keys by city zone.
- Single app instance SSE memory -> horizontally scale stateless Spring Boot pods behind a load balancer using Redis Pub/Sub.
- Straight-line Haversine ETA -> replace with cached road-routing API + live traffic.

---

## 3. Important Technical Decisions & Trade-Offs (Cheat Sheet)

- **Modular monolith** vs. microservices -> simpler to build, debug, and test for a single-city challenge.
- **SSE** vs. WebSocket -> native fit for `GET /api/orders/:id/track`, one-way push.
- **Pessimistic/conditional DB locking** vs. Java `synchronized` -> works safely across multiple servers.
- **Redis GEO + heartbeat ZSET** vs. PostgreSQL GPS polling -> protects DB from high-frequency writes.
- **Haversine ETA** vs. Google Maps API -> fast, free, deterministic v1 (trade-off: ignores road turns & traffic).
- **Grounded context + fallback** vs. raw LLM -> prevents hallucination and works offline in evaluation environments.

---

## 4. End-to-End Walkthrough Checklist (For Live Demos)

Follow this verified demo flow (base URL `http://localhost:8081`):
1. Register/Login as Customer, Restaurant, Rider A, Rider B, Rider C.
2. Customer places an order (retry with same `Idempotency-Key` -> prove `201` replay with no duplicate order!).
3. Try accepting the order before payment -> prove blocked (`409 Conflict`).
4. Send forged webhook -> prove rejected (`401 Unauthorized`). Send stale-timestamp webhook -> prove rejected (`401 Unauthorized`). Send valid webhook -> succeeds (`200 OK`). Send duplicate `eventId` -> prove idempotent `200 OK` (`duplicate: true`, processed only once!).
5. Restaurant accepts -> marks `READY`.
6. Rider A (1 km, Avail), Rider B (2 km, Avail), Rider C (0.5 km, Busy) ping location -> prove Rider A gets Offer #1!
7. Run double-accept concurrency test (`DispatchConcurrencyIntegrationTest`) -> prove only 1 wins (`200`) and others get `409`!
8. Open `GET /api/orders/{id}/track` SSE stream -> send Rider A GPS pings -> show live lat/lng + dropping ETA!
9. Call `POST /api/support/ask` with *"Where is my order?"*, *"When will my order arrive?"*, and *"Why is my delivery late?"* -> show exact grounded `facts`!
10. Stop Rider A pings for 60s -> show marked `OFFLINE` and ETA honestly `null`!

