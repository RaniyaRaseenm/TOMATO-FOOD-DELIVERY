# 01 — Technology Stack Explained

> **Status:** **Implemented — reflects the actual stack used across M1–M7 (Java 21, Spring Boot 3.4.5, PostgreSQL 16, Redis 7, Flyway V1–V4, JUnit 5/Mockito, Docker).**

This document explains **every single technology required by the assignment PDF (p. 7)** in beginner-friendly English. For each one, it answers five questions:
1. What it is.
2. Why we use it.
3. What problem it solves in Tomato.
4. Where it is used in the project.
5. How it communicates with other components.

---

## 1. Java 21

- **What it is:** The primary programming language used to build the Tomato backend. Java 21 is a Long-Term Support (LTS) release with modern features like `record` classes (concise immutable data objects), pattern matching, and enhanced concurrency (virtual threads if needed).
- **Why we use it:** Required by the PDF; strongly typed, reliable, widely used in enterprise backends, and has a huge ecosystem for Spring Boot, security, and testing.
- **What problem it solves in Tomato:** Keeps complex order states, money amounts (`BigDecimal`), coordinates, and concurrent dispatch logic type-safe and less prone to runtime bugs.
- **Where it is used in the project:** All backend source code under `src/main/java/com/tomato/` and tests under `src/test/java/com/tomato/`.
- **How it communicates with other components:** Compiled bytecode runs inside the JVM (inside a Docker container), connecting to PostgreSQL via JDBC, Redis via a Redis client library (e.g., Lettuce via Spring Data Redis), and clients over HTTP/SSE.

---

## 2. Spring Boot 3

- **What it is:** A Java framework that removes boilerplate setup and gives us ready-made building blocks for REST APIs, dependency injection, database access, validation, scheduling, and configuration.
- **Why we use it:** Required by the PDF; lets us build a production-style backend quickly with clean layered architecture (Controller -> Service -> Repository).
- **What problem it solves in Tomato:** Manages web routing, JSON serialization, `@Transactional` database transactions, `@Scheduled` background jobs (e.g., 60s offline rider detection, 30s offer timeout checks), input validation, and centralized error handling.
- **Where it is used in the project:** `TomatoApplication`, REST controllers, services, schedulers, Redis Stream/PubSub listeners, and configuration classes (`TomatoProperties`, `SecurityConfig`, `ProductionSecurityValidator`).
- **How it communicates with other components:** Receives HTTP requests from Customers, Restaurants, Riders, and Payment Webhooks; talks to PostgreSQL, Redis, SSE clients, and (optionally) an external LLM API.

---

## 3. Spring Security + JWT (JSON Web Token)

- **What it is:**
  - **Spring Security** is a security gatekeeper that intercepts every incoming HTTP request before it reaches your controllers.
  - **JWT** is a digitally signed, tamper-proof token (like a stamped wristband at an event) that stores the user's ID and role (`CUSTOMER`, `RESTAURANT`, `RIDER`, `ADMIN`).
- **Why we use it:** Required by the PDF (M1 and Tech Stack). JWTs are *stateless*, meaning the server doesn't have to store session objects in memory — making it easy to scale horizontally.
- **What problem it solves in Tomato:** Proves *who* the caller is (authentication) and *what* they are allowed to do (authorization) — e.g., stopping a Customer from calling a Rider location endpoint, or stopping Rider A from reading Rider B's dispatch offers.
- **Where it is used in the project:** `SecurityConfig`, `JwtService`, `JwtAuthenticationFilter`, `AuthController`/`AuthService`, `SecurityUtils`, and `@PreAuthorize` / ownership checks across M1–M7.
- **How it communicates with other components:** Clients send `Authorization: Bearer <token>` on every protected HTTP request (and SSE connection). The security filter validates the signature, loads the user ID & role into Spring's `SecurityContext`, and allows or rejects (`401`/`403`) the request before business logic runs.

---

## 4. PostgreSQL

- **What it is:** A powerful open-source relational database (SQL) that stores structured data permanently on disk.
- **Why we use it:** Required by the PDF. It supports strong **ACID transactions**, constraints (`UNIQUE`, foreign keys, partial unique indexes), and **row-level locking**.
- **What problem it solves in Tomato:** Guarantees data **truth and integrity** where mistakes cost real money:
  - Prevents two riders from accepting the same order (`SELECT ... FOR UPDATE` / conditional `UPDATE` + partial unique index).
  - Guarantees a rider never exceeds carrying capacity.
  - Ensures each payment webhook event is processed only once (`UNIQUE` constraint).
  - Preserves complete order history and state transitions permanently.
- **Where it is used in the project:** All persistent tables managed by Flyway `V1`–`V4` (`users`, `restaurants`, `menu_items`, `riders`, `orders`, `order_items`, `order_status_history`, `dispatch_jobs`, `dispatch_offers`, `payments`, `webhook_events`, `idempotency_keys`).
- **How it communicates with other components:** Accessed by Spring Boot through Spring Data JPA / Hibernate (and native/JPQL conditional updates where exact SQL control matters) over TCP port `5432`.

---

## 5. Redis

- **What it is:** An ultra-fast **in-memory** key-value data store (data lives in RAM instead of spinning on disk, so reads/writes take microseconds to milliseconds).
- **Why we use it:** Required by the PDF for **GEO queries, caching, and dispatch coordination** (and Pub/Sub for multi-instance live tracking).
- **What problem it solves in Tomato:**
  - **Frequent GPS ingestion (5-second design target; 20s opt-in in current frontend):** Handling many rider pings per second without overloading PostgreSQL.
  - **Fast nearest-rider search:** `Redis GEO` (`GEOADD` / `GEOSEARCH`) finds nearby riders within a radius sorted by distance in milliseconds.
  - **Silent rider detection:** Keys with a **60-second TTL** (Time To Live) automatically expire when a rider stops pinging.
  - **Fast caching / excluded rider sets:** Remembers which riders already rejected or timed out for an order.
  - **Pub/Sub broadcasting:** Pushes live tracking events across server instances.
- **Where it is used in the project:** M3 (`RiderLocationRedisRepository`), M4 (`DispatchEngine` / `DispatchStreamService`), and M5 (`TrackingPubSubBridge`).
- **How it communicates with other components:** Accessed by Spring Boot via Spring Data Redis (Lettuce client) over TCP port `6379`.

---

## 6. Redis Streams

- **What it is:** A built-in Redis data structure that works like a lightweight, persistent **append-only message queue** (similar in concept to a simpler Apache Kafka). Producers append events; consumer groups read and acknowledge (`XACK`) them asynchronously.
- **Why we use it:** Required by the PDF (p. 7: *"Asynchronous dispatch queue"*).
- **What problem it solves in Tomato:** When a restaurant marks an order `READY`, we do **not** want the restaurant's HTTP API request to freeze for 30+ seconds waiting for a rider to accept! Instead, the API immediately publishes a dispatch event to `dispatch:stream` and returns `200 OK`. A background **Async Dispatch Worker** reads from the stream, offers the order to the nearest rider, waits up to 30 seconds, and moves to the next rider if needed.
- **Where it is used in the project:** M4 (`DispatchStreamService` producer/consumer group worker for `dispatch:stream` backed by durable PostgreSQL `dispatch_jobs`).
- **How it communicates with other components:** The Order Service (M2) appends a message (`XADD`) to Redis Streams inside/after the `READY` transition. The Dispatch Worker reads messages (`XREADGROUP`), queries Redis GEO (M3) and PostgreSQL, creates `dispatch_offers`, and acknowledges (`XACK`) once processed.

---

## 7. Spring WebSocket / SSE (Server-Sent Events)

- **What it is:** Two ways for a server to **push** live updates to a client without the client constantly polling/refreshing:
  - **SSE (`SseEmitter`):** One-way stream (Server -> Client) over regular HTTP (`Content-Type: text/event-stream`).
  - **WebSocket:** Two-way full-duplex channel over a dedicated `ws://` connection.
- **Why we use it:** Required by the PDF (M5 & Tech Stack). **Proposed primary choice: SSE**, because:
  1. The PDF explicitly names the endpoint `GET /api/orders/:id/track` — a standard HTTP `GET` request.
  2. Live order tracking is **one-way** (server pushes rider lat/lng, status, ETA to the customer).
  3. Works smoothly with standard HTTP proxies, browsers (`EventSource`), and `curl` testing.
- **What problem it solves in Tomato:** Customers see the rider moving, status changing (`PICKED_UP`, `DELIVERED`), and ETA updating live without repeatedly refreshing the page or hammering the backend with polling requests.
- **Where it is used in the project:** M5 (`TrackingController`, `TrackingService`, `SseEmitterRegistry`, `TrackingPubSubBridge`, `EtaCalculator`).
- **How it communicates with other components:** Customer opens `GET /api/orders/{id}/track`. Whenever M2 (status), M3 (rider location), or M4 (assignment) changes, an event is published to Redis Pub/Sub; the tracking service pushes a formatted JSON event down the open SSE connection.

---

## 8. JUnit 5 + Mockito

- **What it is:**
  - **JUnit 5** is Java's standard testing framework for running automated unit and integration tests.
  - **Mockito** creates lightweight "fake" (mock) dependencies so you can test one class in isolation without needing a real database or Redis server for fast unit tests.
- **Why we use it:** Required by the PDF (p. 7).
- **What problem it solves in Tomato:** Proves our critical logic works reliably — illegal order transitions are blocked, forged/replayed webhooks are rejected, AI never invents data, and **two concurrent threads trying to accept the same order result in exactly one winner**.
- **Where it is used in the project:** `src/test/java/com/tomato/...` unit, MockMvc security, and real PostgreSQL/Redis integration & concurrency tests (run via `./mvnw test` / `.\mvnw.cmd test`).
- **How it communicates with other components:** Executed via the build tool (`mvn test` or `./gradlew test`), asserting outputs from services, controllers, and repositories.

---

## 9. Docker

- **What it is:** A containerization tool that packages an application and its exact runtime (Java 21, libraries, PostgreSQL, Redis) into isolated, repeatable containers.
- **Why we use it:** Required by the PDF (*"Deployment and environment consistency"*).
- **What problem it solves in Tomato:** Eliminates *"it works on my machine"* problems. Any interviewer or evaluator can start PostgreSQL, Redis, and the Tomato Spring Boot backend with one `docker compose up` command.
- **Where it is used in the project:** Multi-stage `Dockerfile` and `docker-compose.yml` orchestrating `app` (host port `8081`), `postgres`, and `redis`.
- **How it communicates with other components:** Docker creates a private virtual network where the `app` container reaches PostgreSQL at hostname `postgres:5432` and Redis at `redis:6379`, while exposing the API port (e.g., `8080`) to your machine.

---

## Quick Comparison: Why Both PostgreSQL AND Redis?

| Question | PostgreSQL | Redis |
| --- | --- | --- |
| Where does data live? | Disk (durable) | RAM (ultra-fast; optional persistence) |
| Best for | Orders, payments, users, audit history, locks | Frequent GPS pings (20s opt-in in current frontend), nearest-rider GEO search, 60s TTL, dispatch stream |
| If it restarts | Data is safe forever | Ephemeral caches/heartbeats rebuild; Streams can persist with AOF |
| Analogy | Bank ledger book | Kitchen order board & live GPS radar |

