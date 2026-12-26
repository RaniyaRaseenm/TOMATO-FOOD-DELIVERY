# 09 — Module M5: Real-Time Tracking & ETA

> **Status:** **Implemented and Verified** — Maven build (`BUILD SUCCESS`), **`148/148`** tests passed (`122` M1–M4 + `2` new M3 event-publishing tests + `24` M5 unit, concurrency, WebMvc, PostgreSQL & real Redis Pub/Sub integration tests), and **`27/27`** live HTTP/SSE/Redis Pub/Sub assertions passed on port `8081`.
> **PDF Priority:** High | **Estimated Marks Category:** `Tracking` (**15 marks — tied #2 highest!**)

---

## 1. Purpose

Push **live order updates** to the owning customer (and `ADMIN`) without repeatedly refreshing the page: the rider's current latitude/longitude, the current order status, online/availability state, and the continuously updated estimated delivery time (ETA).

Real-world analogy: Instead of walking to the front door every 5 seconds to check if the pizza arrived (*HTTP polling*), the delivery app keeps a one-way push channel open (*Server-Sent Events*) and updates your screen immediately whenever the rider moves, goes offline, or the order status changes.

---

## 2. Requirements from the PDF (p. 6)

- Customers receive real-time updates **without repeatedly refreshing the page**.
- Use **Spring WebSocket or Server-Sent Events (SSE)** — implemented with Spring **`SseEmitter`**.
- **Mandatory endpoint:** `GET /api/orders/{orderId}/track` (SSE stream, `text/event-stream`).
- **Companion snapshot endpoint:** `GET /api/orders/{orderId}/track/snapshot` (one-shot JSON snapshot).
- Communicates:
  1. **Rider latitude and longitude** (`riderLocation`)
  2. **Current order status** (`orderStatus`)
  3. **Estimated delivery time (ETA)** (`estimatedArrivalMinutes`, `estimatedArrivalAt`)
- Access restricted strictly to the owning **`CUSTOMER`** and **`ADMIN`** (`401` unauthenticated, `403` wrong customer / `RESTAURANT` / `RIDER`, `404` missing order).

---

## 3. Complete Workflow (SSE + Redis Pub/Sub)

```mermaid
sequenceDiagram
    participant C as Customer / Admin Client
    participant API as TrackingController (SSE)
    participant Svc as TrackingService
    participant Reg as SseEmitterRegistry
    participant RD as Redis Pub/Sub (order:tracking:{id})
    participant Evt as TrackingEventListener (AFTER_COMMIT)
    participant Src as Order / Dispatch / Rider Services

    C->>API: GET /api/orders/101/track (Accept: text/event-stream)
    API->>Svc: subscribe(orderId, caller) — verify ownership / ADMIN
    Svc->>Svc: buildSnapshot() from PostgreSQL + Redis GEO
    Svc->>Reg: openStream(orderId, tracking-snapshot)
    Reg-->>C: Immediate SSE event: tracking-snapshot

    loop Status change, rider GPS ping, or offline transition
        Src->>Evt: Spring event (AFTER_COMMIT)
        Evt->>RD: PUBLISH order:tracking:101 (TrackingEventPayload JSON)
        RD-->>Reg: TrackingPubSubBridge.onMessage() -> deliver()
        Reg-->>C: SSE event: location-updated / order-status-updated / eta-updated / tracking-unavailable
    end

    Note over C,Reg: On DELIVERED or CANCELLED
    Reg-->>C: Final SSE event + atomic bucket detach + complete()
```

---

## 4. How ETA Is Calculated (Haversine v1 Formula)

Implemented in [EtaCalculator.java](file:///C:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/tracking/EtaCalculator.java) with configurable properties (`application.yml` / `.env`):

| Property | Env Var | Default |
| --- | --- | --- |
| `tomato.tracking.average-speed-kmh` | `TRACKING_AVERAGE_SPEED_KMH` | `25.0` |
| `tomato.tracking.road-distance-factor` | `TRACKING_ROAD_DISTANCE_FACTOR` | `1.3` |
| `tomato.tracking.pickup-buffer-minutes` | `TRACKING_PICKUP_BUFFER_MINUTES` | `3` |
| `tomato.tracking.sse-timeout-ms` | `TRACKING_SSE_TIMEOUT_MS` | `300000` |
| `tomato.tracking.heartbeat-interval-ms` | `TRACKING_HEARTBEAT_INTERVAL_MS` | `25000` |
| `tomato.tracking.max-emitters-per-order` | `TRACKING_MAX_EMITTERS_PER_ORDER` | `50` |
| `tomato.tracking.pubsub-enabled` | `TRACKING_PUBSUB_ENABLED` | `true` |

Rules:
- **`PLACED` / `ACCEPTED` / `CANCELLED`:** ETA is `null` (never fabricated).
- **`READY` (rider assigned & live):** `(distance(rider -> restaurant) + distance(restaurant -> customer)) × roadDistanceFactor ÷ speedKmPerMin` rounded up (min `1 min`) + `pickupBufferMinutes`.
- **`PICKED_UP` (rider assigned & live):** `distance(rider -> customer) × roadDistanceFactor ÷ speedKmPerMin` rounded up (min `1 min`).
- **`DELIVERED`:** ETA is `0`, `estimatedArrivalAt = updatedAt`.
- **Unassigned, offline rider, or missing/invalid/non-finite GPS coordinates:** ETA is `null`.

> **Limitation:** Haversine computes straight-line great-circle distance multiplied by a configurable `roadDistanceFactor` (`1.3`). It does not model turn-by-turn road networks or live traffic congestion.

---

## 5. Files and Classes Involved

### `com.tomato.tracking`
- [TrackingController.java](file:///C:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/tracking/TrackingController.java) — `GET /api/orders/{orderId}/track` (SSE) and `GET /api/orders/{orderId}/track/snapshot` (JSON)
- [TrackingService.java](file:///C:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/tracking/TrackingService.java) — ownership enforcement, authoritative PG + Redis GEO snapshot builder, stream subscription
- [EtaCalculator.java](file:///C:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/tracking/EtaCalculator.java) — WGS84 coordinate validation, Haversine distance, status-aware ETA estimation
- [SseEmitterRegistry.java](file:///C:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/tracking/SseEmitterRegistry.java) — per-key atomic `ConcurrentHashMap` emitter registry (`compute`, `computeIfPresent`, `remove`), per-order cap eviction, heartbeat comments, terminal cleanup
- [TrackingEventListener.java](file:///C:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/tracking/TrackingEventListener.java) — `AFTER_COMMIT` listeners for `OrderStatusChangedEvent`, `RiderLocationUpdatedEvent`, `RiderOfflineEvent` with batched restaurant lookups and ETA deduplication
- [TrackingPubSubBridge.java](file:///C:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/tracking/TrackingPubSubBridge.java) — Redis Pub/Sub publisher & `MessageListener` on `order:tracking:<orderId>` with automatic local fallback when disabled or Redis fails
- [TrackingPubSubConfig.java](file:///C:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/tracking/TrackingPubSubConfig.java) — conditional `RedisMessageListenerContainer` subscribed to `PatternTopic("order:tracking:*")`
- DTOs: [RiderLocationDto.java](file:///C:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/tracking/dto/RiderLocationDto.java), [TrackingEventPayload.java](file:///C:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/tracking/dto/TrackingEventPayload.java), [TrackingSnapshotResponse.java](file:///C:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/tracking/dto/TrackingSnapshotResponse.java)

### Supporting Event Hooks (M2/M3) & Error Handling
- [RiderLocationUpdatedEvent.java](file:///C:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/rider/RiderLocationUpdatedEvent.java) & [RiderOfflineEvent.java](file:///C:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/rider/RiderOfflineEvent.java)
- [OrderRepository.java](file:///C:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/order/OrderRepository.java) — added `findByAssignedRiderIdAndStatusIn(...)`
- [RiderService.java](file:///C:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/rider/RiderService.java) & [RiderOfflineService.java](file:///C:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/rider/RiderOfflineService.java) — publish events after DB/Redis succeed
- [GlobalExceptionHandler.java](file:///C:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/common/exception/GlobalExceptionHandler.java) — clears endpoint `PRODUCIBLE_MEDIA_TYPES_ATTRIBUTE` and writes JSON directly when `Accept: text/event-stream` requests hit `403`/`404`/`500`, avoiding `HttpMediaTypeNotAcceptableException`

---

## 6. SSE Event Types & Response Shape

Emitted SSE event names:
- `tracking-snapshot` — immediate initial snapshot on connect/reconnect
- `order-status-updated` — status changes (incl. `PICKED_UP`, `DELIVERED`, `CANCELLED`, and rider assignment)
- `location-updated` — rider GPS pings for active `READY`/`PICKED_UP` orders
- `eta-updated` — emitted when computed `estimatedArrivalMinutes` changes (deduplicated per JVM)
- `tracking-unavailable` — emitted when assigned rider goes offline manually or after 60s silence

Example payload (`TrackingSnapshotResponse`):

```text
id: 6d9b7c12-...-4
event: location-updated
data: {"orderId":"6d9b7c12-...","orderStatus":"PICKED_UP","riderAssigned":true,"riderLocation":{"latitude":12.976,"longitude":77.625},"locationUpdatedAt":"2026-12-24T16:14:12Z","riderOnline":true,"estimatedArrivalMinutes":7,"estimatedArrivalAt":"2026-12-24T16:21:12Z","trackingAvailable":true,"lastUpdatedAt":"2026-12-24T16:14:12Z","message":"Rider is on the way (ETA is an estimate)"}
```

---

## 7. Redis Keys & Database Tables Involved

- **PostgreSQL (no new migration — reuses `V1`–`V3`):** `orders`, `restaurants`, `riders`
- **Redis:**
  - `order:tracking:{orderId}` — Pub/Sub channel for real-time multi-instance fan-out
  - `riders:geo`, `riders:last_ping`, `rider:heartbeat:{riderId}` — live coordinates & heartbeat (from M3)

---

## 8. Concurrency Hardening & Error Handling

- **Zero global locks / zero `synchronized` business logic** in `SseEmitterRegistry`:
  - `register` / `registerEntry` uses `ConcurrentHashMap.compute` for atomic per-order bucket creation and `maxEmittersPerOrder` eviction, completing evicted emitters **outside** the map update.
  - `removeEntry` / `removeEmitter` uses `AtomicBoolean` idempotency guards + `ConcurrentHashMap.computeIfPresent` so concurrent registrations are never dropped when another emitter closes.
  - Terminal `deliver` atomically detaches the current bucket via `emittersByOrder.remove(orderId)`, marks entries removed, delivers the terminal event, and completes each emitter outside the map.
  - `openStream` never inserts already-terminal orders (`DELIVERED`/`CANCELLED`) into `emittersByOrder`.
- **SSE error serialization fix:** Clients sending `Accept: text/event-stream` now receive proper JSON `401`, `403`, and `404` responses instead of failing content negotiation with HTTP `500`.
- **Redis outages:** `TrackingService` logs a warning and falls back to the last PostgreSQL snapshot; `TrackingPubSubBridge` falls back to local emitter delivery when Redis Pub/Sub fails.

---

## 9. Tests & Live Verification Results (`2026-12-24`)

### Maven Build & Suite (`C:\tools\apache-maven\bin\mvn.cmd -o -B clean package`)
- Result: **`BUILD SUCCESS` (`53.924 s`), `148/148` tests passed (`0` failures, `0` errors, `0` skipped)**.
- M5 test classes:
  - `EtaCalculatorTest` (`3/3`)
  - `SseEmitterRegistryTest` (`6/6` — incl. concurrent registration cap & concurrent registration vs terminal cleanup)
  - `TrackingServiceTest` (`3/3`)
  - `TrackingSecurityWebMvcTest` (`3/3`)
  - `TrackingEventListenerTest` (`4/4`)
  - `TrackingPubSubBridgeTest` (`3/3`)
  - `TrackingIntegrationTest` (`1/1` — real PG + Redis, `pubsub-enabled=false`)
  - `TrackingPubSubIntegrationTest` (`1/1` — real PG + **real Redis Pub/Sub**, `pubsub-enabled=true`)
- New M3 event-publishing tests: `RiderServiceTest` (`13/13`, +1), `RiderOfflineDetectionJobTest` (`6/6`, +1).

### Live Verification on Port `8081` (`27/27` Assertions Passed)
- App booted healthy with `TRACKING_PUBSUB_ENABLED=true` and `DISPATCH_STREAM_ENABLED=true`.
- `401` JSON on unauthenticated `/track` (SSE) & `/track/snapshot`; `403` JSON on other customer, `RESTAURANT`, and `RIDER`; `404` JSON on missing order with `Accept: text/event-stream` (not `500`).
- Immediate `tracking-snapshot` (`PLACED`), M4 async dispatch offer & accept, `order-status-updated` (`PICKED_UP`), `eta-updated`, `ADMIN` simultaneous stream delivery.
- Closer GPS ping delivered `location-updated` with decreased ETA.
- Rider going offline delivered `tracking-unavailable` with `trackingAvailable=false` & `estimatedArrivalMinutes=null`.
- Reconnection delivered fresh authoritative offline snapshot.
- `DELIVERED` and `CANCELLED` delivered terminal events and closed all open SSE streams cleanly.
- `docker exec tomato-redis redis-cli PSUBSCRIBE order:tracking:*` confirmed live Redis Pub/Sub traffic.

---

## 10. Remaining Known Limitations

- **Straight-line ETA:** Haversine × `roadDistanceFactor` does not account for real road geometry or live traffic.
- **JVM-local ETA deduplication:** `TrackingEventListener.lastPublishedEtaByOrder` is per instance; in a multi-node deployment an unchanged ETA may occasionally re-emit once after a node switch.
- **Single-instance `openStream` race window:** In `openStream`, a non-terminal emitter is registered right before sending `tracking-snapshot` so concurrent updates aren't missed (rarely, a concurrent live update could arrive just before `tracking-snapshot`).
- **Redis outage snapshot:** When Redis throws `ServiceUnavailableException` for a rider flagged `online=true` in PostgreSQL, `trackingAvailable` remains `true` with last saved PostgreSQL coordinates and a `"temporarily unavailable"` message.
- **Payment gate in live test:** M6 (Payment Webhooks) is not implemented yet, so live verification set `payment_status = 'SUCCEEDED'` directly in PostgreSQL to advance Order 1 past `PLACED`.
