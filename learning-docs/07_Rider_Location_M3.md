# 07 — Module M3: Rider Location Management

> **Status:** **Implemented and Verified** — Maven build (`BUILD SUCCESS`), `100/100` tests passed (`74` existing M1/M2 + `26` new M3 incl. live Redis integration), and `43/43` live HTTP/Redis/PostgreSQL assertions passed on port `8081`.
> **PDF Priority:** **Critical** | **Estimated Marks Category:** `Location` (**10 marks**)

---

## 1. Purpose

Track every active delivery rider's GPS coordinates in near real time (illustrative 5-second target; the current frontend sends **opt-in Auto GPS pings every 20 seconds**), find the **nearest available rider** quickly for dispatch (M4), and automatically mark riders **offline** if they stop sending pings for **60 seconds**.

Real-world analogy: An air traffic control radar screen. Planes ping every few seconds. If a plane's signal disappears for 60 seconds, the tower drops it from the "available nearby" radar so it isn't assigned a landing runway.

---

## 2. Requirements from the PDF (p. 5)

- Riders send location pings periodically (opt-in **every 20 seconds** in the current frontend; backend accepts any interval).
- Store latitude and longitude.
- Find the nearest available rider.
- Detect riders who have stopped sending location updates.
- Mark riders **offline** after **60 seconds** without a ping.
- **Redis GEO** is recommended.

---

## 3. Complete Workflow (Implemented)

```mermaid
flowchart TD
    Ping["Rider sends POST /api/riders/location\n(latitude, longitude) every 5s"] --> Validate["Validate RIDER role (JWT)\n& finite bounds (-90..90, -180..180)"]
    Validate --> DBFlush["PostgreSQL: recordLocationPing()\nsaveAndFlush() inside @Transactional"]
    DBFlush --> Geo["Redis GEOADD riders:geo lng lat riderId"]
    Geo --> ZSet["Redis ZADD riders:last_ping nowMs riderId"]
    ZSet --> HB["Redis SET rider:heartbeat:riderId = nowMs\nEX 60 seconds"]
    HB -.->|"Redis error (503)\nrolls back DB tx"| Rollback["PostgreSQL Rollback"]

    Job["RiderOfflineDetectionJob\n(fixedDelay = 10s default)"] --> Scan["Union of Redis ZRANGEBYSCORE riders:last_ping\n& PostgreSQL online + last_ping_at < cutoff"]
    Scan --> PerRider["RiderOfflineService.markRiderOfflineIfStale\n(per-rider @Transactional)"]
    PerRider --> Guard{"Fresh ping arrived\nin DB or Redis?"}
    Guard -->|"Yes"| Skip["Skip (preserve reconnect)"]
    Guard -->|"No"| OfflineDB["PostgreSQL markOffline() + saveAndFlush()"]
    OfflineDB --> Remove["Redis ZREM riders:geo, riders:last_ping\nDEL rider:heartbeat:riderId"]
```

*(Redis Pub/Sub broadcasting for active orders will be wired in M5: Real-Time Tracking & ETA.)*

---

## 4. Subtle Gotcha (Great Interview Point!)

**Why can't we just put a 60-second TTL on a rider inside `riders:geo`?**

Because in Redis, a `GEO` key is internally a **Sorted Set (`ZSET`)**. Redis only supports TTL on the **entire key** (`riders:geo`), **not** on individual members inside it!

**Our solution (clean & rock-solid):**
1. `riders:geo` holds coordinates for fast `GEOSEARCH` radius queries.
2. `rider:heartbeat:{riderId}` has a `60s` TTL (quick O(1) check: *"is this rider alive right now?"*).
3. `riders:last_ping` (a regular Sorted Set where `score = epoch milliseconds`) lets `RiderOfflineDetectionJob` find *all* riders with `score < now - 60_000` in **O(log N + M)** time — without scanning every key in Redis!
4. When detected as silent for >60s, `RiderOfflineService` marks `is_online = false, availability_status = 'OFFLINE'` in PostgreSQL (preserving `last_lat`, `last_lng`, `last_ping_at`, and `active_order_count`) and removes them from `riders:geo`, `riders:last_ping`, and `rider:heartbeat:{riderId}`.

*(Note: Remember Redis `GEOADD` takes `(longitude, latitude)` — **lng first, lat second!** `RiderLocationRedisRepository` writes `new Point(longitude, latitude)` and tests verify this with known Bangalore coordinates.)*

---

## 5. Files and Classes Involved

- `src/main/java/com/tomato/rider/Rider.java` — JPA entity (`recordLocationPing`, `setOnlineStatus`, `markOffline`, `hasAvailableCapacity`)
- `src/main/java/com/tomato/rider/RiderAvailabilityStatus.java` — Enum (`AVAILABLE`, `BUSY`, `OFFLINE`)
- `src/main/java/com/tomato/rider/RiderRepository.java` — `findByUserId`, `findByOnlineTrueAndLastPingAtBefore`
- `src/main/java/com/tomato/rider/RiderLocationRedisRepository.java` — Redis GEO, `riders:last_ping` ZSET, heartbeat key, consistent `ServiceUnavailableException` wrapping across all 5 methods
- `src/main/java/com/tomato/rider/RiderService.java` — Role checks, finite coordinate/query validation, DB-flush-before-Redis transactional writes, over-fetching nearby lookup
- `src/main/java/com/tomato/rider/RiderOfflineService.java` — Separate Spring bean for per-rider `@Transactional` offline transition with DB/Redis reconnect race guards
- `src/main/java/com/tomato/rider/RiderOfflineDetectionJob.java` — `@Scheduled` sweep combining Redis ZSET scan + PostgreSQL fallback
- `src/main/java/com/tomato/rider/RiderController.java` — REST endpoints under `/api/riders`
- `src/main/java/com/tomato/rider/dto/` — `LocationUpdateRequest`, `AvailabilityUpdateRequest`, `RiderProfileResponse`, `NearbyRiderResponse`
- `src/main/java/com/tomato/common/exception/ServiceUnavailableException.java` — Maps Redis outages to HTTP `503 Service Unavailable`

---

## 6. Important Methods and Their Responsibilities

| Class.Method | Responsibility |
| --- | --- |
| `RiderService.updateLocation` | Resolves rider from JWT `userId`, validates finite WGS84 bounds, flushes PostgreSQL, writes Redis GEO + ZSET + 60s heartbeat; rolls back DB on Redis failure (`503`). |
| `RiderService.updateAvailability` | Toggles rider `online` state while preserving `BUSY` when `activeOrderCount >= maxCapacity`. Going offline removes Redis entries transactionally. |
| `RiderService.getMyProfile` | Returns authenticated rider's PostgreSQL profile with best-effort Redis `heartbeatAlive` (`null` if Redis is down). |
| `RiderService.findNearbyRiders` | `ADMIN`-only. Over-fetches Redis GEO (`min(max(limit * 5, 50), 500)`), batch-loads PostgreSQL rows, filters live heartbeat & capacity, returns sorted ascending by distance. |
| `RiderOfflineDetectionJob.detectAndMarkOfflineRiders` | Scans both `riders:last_ping` and PostgreSQL `findByOnlineTrueAndLastPingAtBefore`, isolating per-rider failures. |
| `RiderOfflineService.markRiderOfflineIfStale` | Per-rider `@Transactional` helper: purges orphan Redis IDs, re-checks both DB and Redis so just-reconnected riders are never marked offline, updates DB then removes Redis keys. |

---

## 7. API Request and Response Examples

### `POST /api/riders/location` (`RIDER` only)
Request:
```json
{
  "latitude": 12.9750,
  "longitude": 77.5980
}
```
Response (`200 OK`):
```json
{
  "riderId": "8f2a...",
  "userId": "3c1b...",
  "online": true,
  "availabilityStatus": "AVAILABLE",
  "activeOrderCount": 0,
  "maxCapacity": 2,
  "hasAvailableCapacity": true,
  "lastLatitude": 12.975,
  "lastLongitude": 77.598,
  "lastPingAt": "2026-12-24T03:57:36Z",
  "heartbeatAlive": true
}
```

### `PATCH /api/riders/availability` (`RIDER` only)
Request:
```json
{ "online": false }
```
Response (`200 OK`): Same `RiderProfileResponse` shape with `"online": false, "availabilityStatus": "OFFLINE", "heartbeatAlive": false`.

### `GET /api/riders/me` (`RIDER` only)
Response (`200 OK`): `RiderProfileResponse` resolved strictly from the caller's JWT user ID.

### `GET /api/riders/nearby?latitude=12.9716&longitude=77.5946&radiusKm=8&limit=1&availableOnly=true` (`ADMIN` only)
Response (`200 OK`):
```json
[
  {
    "riderId": "8f2a...",
    "userId": "3c1b...",
    "latitude": 12.9750006182277,
    "longitude": 77.5979992747307,
    "distanceKm": 0.528,
    "online": true,
    "availabilityStatus": "AVAILABLE",
    "activeOrderCount": 0,
    "maxCapacity": 2,
    "hasAvailableCapacity": true,
    "lastPingAt": "2026-12-24T03:57:36Z",
    "heartbeatAlive": true
  }
]
```

---

## 8. Database Tables & Redis Keys Involved

- **PostgreSQL (no schema changes — uses `V1` `riders` table):** `is_online`, `availability_status`, `active_order_count`, `max_capacity`, `last_lat`, `last_lng`, `last_ping_at`, `version`
- **Redis:** `riders:geo`, `riders:last_ping`, `rider:heartbeat:{riderId}` (TTL = `tomato.rider.offline-threshold-seconds`, default `60s`)
- **Configuration:** `tomato.rider.offline-threshold-seconds` (`60`), `tomato.rider.offline-check-interval-ms` (`10000`)

---

## 9. How the Implementation Works Step by Step

1. A `RIDER` registers (`POST /api/auth/register`), which auto-creates a `riders` row (`OFFLINE`, capacity `2`).
2. The rider pings `POST /api/riders/location` (opt-in every 20 seconds in the current frontend). Identity comes from JWT (`SecurityUtils.getCurrentUser().getUserId()`).
3. `RiderService` rejects `NaN`, `Infinity`, `-Infinity`, and out-of-range coordinates with `400 Bad Request`.
4. PostgreSQL is updated and flushed first (`saveAndFlush`), then Redis GEO + ZSET + 60s heartbeat are updated. If Redis fails, `ServiceUnavailableException` (`503`) rolls back the DB transaction.
5. `ADMIN` (and M4 dispatch internally) queries `GET /api/riders/nearby`. Over-fetching ensures closer `BUSY` or expired-heartbeat riders never starve available riders.
6. Every 10 seconds (`offline-check-interval-ms`), `RiderOfflineDetectionJob` gathers stale IDs from Redis and PostgreSQL, and `RiderOfflineService` marks truly silent riders `OFFLINE` while skipping anyone who reconnected in the meantime.
7. A silent rider who pings again cleanly reconnects: `online = true`, `availabilityStatus = AVAILABLE` (or `BUSY` if at capacity), and fresh Redis GEO/ZSET/heartbeat entries.

---

## 10. Why Particular Technical Decisions Were Made

- **Redis GEO over SQL Haversine scan:** Scanning all riders in PostgreSQL on every dispatch doesn't scale cleanly; Redis GEO uses Geohash + Sorted Set for millisecond radius queries sorted ascending by distance.
- **`riders:last_ping` ZSET + heartbeat key + DB fallback instead of `KEYS *`:** `KEYS *` blocks Redis; `ZRANGEBYSCORE` is O(log N + M), and the DB fallback prevents silent drift.
- **Over-fetching + PostgreSQL availability cross-check:** Redis GEO tells us *who is nearby & recently pinging*; PostgreSQL is the source of truth for `active_order_count < max_capacity`.
- **Separate `RiderOfflineService` bean:** Avoids Spring `@Transactional` self-invocation so each rider transitions in an isolated transaction.
- **No `V3` migration needed:** `V1__initial_schema.sql` already includes every required column, constraint, and `@Version` column on `riders`.

---

## 11. Possible Errors and Edge Cases

- Invalid coordinates (`lat > 90`, `lat < -90`, `lng > 180`, `lng < -180`, `NaN`, `Infinity`, `-Infinity`) -> `400 Bad Request`
- Invalid nearby query (`radiusKm <= 0`, `radiusKm > 100`, `radiusKm = NaN`, `limit < 1`, `limit > 100`) -> `400 Bad Request`
- Unauthenticated calls -> `401 Unauthorized`; `CUSTOMER`/`RESTAURANT` calling rider endpoints, `RIDER` calling `/nearby`, `ADMIN` calling `/location` or `/me` -> `403 Forbidden`
- Redis outage on location ping, offline toggle, or nearby lookup -> `503 Service Unavailable` (with DB transaction rollback on writes)
- Redis outage on `GET /api/riders/me` -> returns authoritative PostgreSQL profile with `heartbeatAlive: null`
- Swapped `(lat, lng)` vs `(lng, lat)` -> tested with real Bangalore coordinates in unit, integration, and live tests
- Rider reconnects after being marked offline (or mid-sweep) -> cleanly restored without clobbering fresh pings
- Rider has an active delivery (`PICKED_UP`) and goes silent -> marked `OFFLINE` so no *new* orders are offered, while `activeOrderCount`, `lastLat`, `lastLng`, and `lastPingAt` are preserved

---

## 12. Tests and Their Results

- **Full Maven build:** `mvn -o -B clean package` (JDK `21.0.13.1`, Maven `C:\tools\apache-maven\bin\mvn.cmd`) -> **`BUILD SUCCESS`** (`31.881 s`)
- **Total suite:** **`100/100` passed** (`0` failures, `0` errors, `0` skipped):
  - Existing M1 + M2 + Foundation: **`74/74`** preserved across 15 test classes
  - `RiderServiceTest`: **`12/12`**
  - `RiderOfflineDetectionJobTest`: **`5/5`**
  - `RiderSecurityWebMvcTest`: **`5/5`**
  - `RiderLocationRedisRepositoryTest`: **`2/2`**
  - `RiderLocationRedisRepositoryIntegrationTest`: **`2/2`** *(live against `localhost:6379`, isolated UUIDs cleaned up in `@AfterEach`)*
- **Live HTTP/DB/Redis verification (port `8081`, PostgreSQL `16.16`, Redis `7`):** **`43/43` assertions passed**:
  - Health (`200 UP`), `401` unauthenticated matrix, `403` role matrix, `400` bounds/`NaN`/`Infinity`/radius/limit checks
  - Direct Redis verification: `GEOPOS` stored `(lng=77.5979992747307, lat=12.9750006182277)`, heartbeat TTL `59s` (`<= 60s`)
  - PDF Rider A/B/C scenario: `limit=1, availableOnly=true` skipped closer `BUSY` Rider C and picked Rider A (`0.528 km`); `availableOnly=false` returned `[C, A, B]`
  - Manual offline toggle (`online=false`) updated DB & removed Rider B from Redis
  - Simulated >60s silence marked Rider A `OFFLINE` in DB and removed from `riders:geo` & `riders:last_ping`; fresh ping reconnected Rider A back online

---

## 13. Real-World Example

Using the PDF example (p. 8): Rider A (`~0.5 km` in our live test, Available), Rider B (`~5.0 km`, Available), Rider C (`~0.06 km`, Busy) all ping every 5s. `GEOSEARCH` returns `[Rider C, Rider A, Rider B]`. Filtering by live heartbeat and PostgreSQL capacity skips Rider C, selecting **Rider A** first! If Rider A's phone loses signal for 65 seconds, the heartbeat expires and `RiderOfflineDetectionJob` marks Rider A `OFFLINE`, so Dispatch picks **Rider B**.
