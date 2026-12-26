# 15 — Technical Glossary (Beginner-Friendly)

Quick plain-English definitions of every technical term used in the TOMATO project.

| Term | Plain-English Meaning | Where Used in Tomato |
| --- | --- | --- |
| **ACID** | Four database guarantees (Atomic, Consistent, Isolated, Durable) that keep transactions safe — "all or nothing". | PostgreSQL transactions in M2, M4, M6 |
| **API (REST)** | Structured HTTP endpoints (like `POST /api/orders`) that apps use to talk to the backend. | Whole Spring Boot app |
| **Asynchronous (Async)** | Doing work in the background instead of making the caller wait until it finishes. | Redis Streams dispatch (M4) |
| **Authentication** | Proving *who* you are (e.g., logging in with email + password to get a JWT). | M1 |
| **Authorization** | Checking *what* you are allowed to do (role + ownership checks). | M1 (all modules) |
| **BCrypt** | A secure, salted, intentionally slow algorithm for hashing passwords before storing them. | M1 `users.password_hash` |
| **Conditional Update** | A SQL `UPDATE` with strict `WHERE` conditions (e.g., `WHERE status = 'READY' AND assigned_rider_id IS NULL`) checked atomically by the database. | M4 double-accept prevention |
| **Consumer Group** | A named team of workers reading from a Redis Stream so each message is handled cleanly and acknowledged (`XACK`). | M4 Async Dispatch Worker |
| **CRUD** | Create, Read, Update, Delete — the basic operations of simple apps. | Basic order/menu APIs |
| **Deadlock** | Two transactions stuck waiting forever for each other's locks. Prevented by locking rows in a consistent order. | M4 PostgreSQL locking |
| **DTO (Data Transfer Object)** | A clean Java class (`record`) representing JSON sent in or out of an API (so we don't expose raw database tables). | All controllers |
| **ETA** | Estimated Time of Arrival — predicted minutes remaining until food reaches the customer. | M5 & M7 |
| **Eventual / Live Push** | Server sending updates automatically as events happen, instead of the client repeatedly asking. | M5 SSE |
| **Hallucination (AI)** | When an AI invents plausible-sounding but fake information. Explicitly forbidden by PDF in M7! | M7 |
| **Haversine Formula** | Math formula that calculates straight-line distance between two `(lat, lng)` GPS points on a sphere (Earth). | M5 ETA calculation |
| **Heartbeat** | A regular "I'm still alive!" ping (every 5s from riders). Missing heartbeats for 60s mark the rider offline. | M3 |
| **HMAC-SHA256** | A cryptographic signature created using a message + a shared secret key to prove a webhook truly came from the payment provider and wasn't modified. | M6 |
| **Horizontal Scaling** | Running multiple copies of the backend server side by side to handle more traffic. | Architecture (stateless JWT + Redis) |
| **Idempotency** | Doing the same operation multiple times (e.g., due to network retries) produces the exact same result as doing it once — no duplicates! | M2 (`Idempotency-Key`) & M6 (`event_id`) |
| **IDOR** | *Insecure Direct Object Reference* — a security bug where User B accesses User A's resource just by guessing its ID. Prevented by ownership checks! | M1 (rider offers, order tracking) |
| **JWT** | JSON Web Token — a signed, tamper-proof string carrying user ID and role in the `Authorization: Bearer` header. | M1 |
| **Locking (Optimistic vs Pessimistic)** | *Optimistic* uses a `version` column and fails on conflict; *Pessimistic* (`SELECT ... FOR UPDATE`) makes competing transactions wait in line until the first finishes. | M2 (`@Version`) & M4 (`FOR UPDATE`) |
| **Partial Unique Index** | A PostgreSQL unique constraint that applies only to rows matching a `WHERE` condition (e.g., only 1 `ACCEPTED` offer per order!). | M4 `dispatch_offers` |
| **Pub/Sub** | Publish/Subscribe messaging — broadcasters send messages to a channel, and all active listeners receive them instantly. | M5 live tracking across instances |
| **Race Condition** | A bug that happens when two operations run at the same time and interfere with each other (e.g., two riders both winning Order #101). | M4 (the #1 challenge!) |
| **RAG / Grounding** | Fetching real facts from a database first and feeding them to an AI so its answer is strictly based on truth. | M7 |
| **Redis GEO** | Redis commands (`GEOADD`, `GEOSEARCH`) that store `(lng, lat)` and rapidly find nearest items within a radius. | M3 & M4 |
| **Redis Streams** | An append-only message queue built into Redis supporting consumer groups and acknowledgements (`XACK`). | M4 |
| **Replay Attack** | Resending a previously captured valid signed message later to trick the server into running it again. Blocked by timestamp window + unique `event_id`. | M6 |
| **Role-Based Access Control (RBAC)** | Restricting endpoints based on user roles (`CUSTOMER`, `RESTAURANT`, `RIDER`, `ADMIN`). | M1 |
| **SSE (Server-Sent Events)** | One-way live stream from server to client over plain HTTP (`text/event-stream`). | M5 `GET /api/orders/:id/track` |
| **State Machine** | A strict rulebook defining allowed states and legal transitions between them. | M2 |
| **Timing Attack** | Guessing a secret byte-by-byte by measuring tiny response-time differences in string comparison. Prevented by `MessageDigest.isEqual`. | M6 |
| **TTL (Time To Live)** | An automatic expiration timer on a Redis key (e.g., 60 seconds for rider heartbeat). | M3 |
| **Webhook** | A server-to-server HTTP callback sent by an external service (like a payment gateway) to notify your backend of an event. | M6 |

