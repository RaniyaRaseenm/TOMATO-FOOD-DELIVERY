# 11 — Module M7: AI-Powered Customer Support

> **Status:** **Implemented & Verified** — `17/17` new M7 tests passing (`180/180` full suite across `42` test classes, `0` failures/errors/skipped) + `32/32` live HTTP/DB/Redis/Webhook assertions passing on port `8081`.
> **PDF Priority:** High | **Estimated Marks Category:** `AI support` (**10 marks**)

---

## 1. Purpose

Answer customer questions about their order in natural language via `POST /api/support/ask` — such as:
- *"Where is my order?"*
- *"Why is my delivery late?"*
- *"When will my order arrive?"*
- *"Where is my rider?"*
- *"What is the payment status?"*
- *"Was my order cancelled?"*
- *"Show order history"*

**Critical rule from PDF (p. 6):** The AI **must retrieve actual information from our backend** and **must never invent an order status or delivery estimate** (zero hallucination!).

Real-world analogy: A customer support agent who is **strictly forbidden from guessing**. Before answering you, they *always* open your real order screen, read the exact status, timestamps, rider GPS, and ETA, and answer strictly using what is on the screen. If something isn't available yet (e.g., no rider assigned or rider offline), they honestly say so.

---

## 2. Requirements from the PDF (p. 6)

- Mandatory endpoint: **`POST /api/support/ask`**
- Example questions:
  - *"Where is my order?"*
  - *"Why is my delivery late?"*
  - *"When will my order arrive?"*
- Must retrieve **actual information from our backend**.
- Must **never invent** an order status or delivery estimate.

---

## 3. Complete Workflow (Implemented — Server-Side Grounding Pattern)

```mermaid
sequenceDiagram
    participant C as Customer / Admin
    participant Ctrl as SupportController
    participant Svc as SupportService
    participant DB as PostgreSQL (orders, restaurants, history, dispatch)
    participant Track as TrackingService (M5 + Redis GEO)
    participant Resp as GroundedSupportResponder
    participant LLM as OpenAiCompatibleLlmClient (optional)

    C->>Ctrl: POST /api/support/ask { orderId, question }
    Ctrl->>Svc: ask(request, caller)
    Svc->>DB: 1. Find orderId (404 if missing)
    Svc->>Svc: 2. Verify owning CUSTOMER or ADMIN (else 403)
    Svc->>DB: 3. Load restaurant, dispatch job/offers, status history
    Svc->>Track: 4. buildSnapshot(order, restaurant) (degrades cleanly if unavailable)
    Svc->>Svc: 5. Build privacy-safe SupportFactsResponse + factual delayReasons
    Svc->>Resp: 6. classifyIntent(question) + isPromptInjectionOrRestricted(question)
    alt Safe supported intent AND LLM enabled
        Svc->>LLM: 7a. generateGroundedAnswer(question, intent, facts)
        LLM->>LLM: Validate output against facts & secrets (timeouts 3s/8s)
        LLM-->>Svc: Optional<String> answer (empty on failure/invalid output)
    end
    opt LLM disabled, skipped, failed, or rejected
        Svc->>Resp: 7b. buildAnswer(question, intent, facts)
    end
    Svc-->>C: 200 OK { answer, grounded: true, responseMode, questionIntent, facts }
```

---

## 4. Why Include a Deterministic Grounded Fallback?

In a hiring challenge, evaluators may run the Docker container **without** a paid OpenAI-compatible API key:
- **Default (`AI_PROVIDER_TYPE=none` or incomplete config):** `OpenAiCompatibleLlmClient.isEnabled()` returns `false`, and `GroundedSupportResponder` produces a deterministic, intent-matched answer built strictly from `SupportFactsResponse`.
- **When fully configured (`providerType`, `apiKey`, `baseUrl`, `model`):** `OpenAiCompatibleLlmClient` calls `<baseUrl>/chat/completions` using Java 21 `HttpClient` and Jackson (zero extra Maven dependencies), enforces `3s` connect / `8s` request timeouts, validates the generated answer against `SupportFactsResponse`, and returns `Optional.empty()` on any error or validation failure so `SupportService` falls back cleanly to `GroundedSupportResponder`.
- **Verifiability:** Every response includes `facts` so callers and evaluators can immediately confirm every claim in `answer` against live PostgreSQL and Redis state.

---

## 5. How We Detect "Why Is My Delivery Late?" Using Real Data

`SupportService.computeDelayReasons(...)` derives factual reasons solely from backend records (empty for `DELIVERED` and `CANCELLED` orders):
- Payment is still `PENDING` while `PLACED`
- Payment status is `FAILED`
- `PLACED` for `>= 10` minutes without restaurant acceptance
- `ACCEPTED` for `>= 20` minutes without restaurant marking `READY`
- `READY` with no assigned rider
- Rejected / expired / awaiting-response dispatch offers (`dispatch_offers` counts)
- `dispatch_jobs.status == WAITING_FOR_RIDER` (with UUID-redacted `lastError` if present) or `FAILED`
- Assigned rider is currently offline (`riderOnline == false`)
- Live tracking is temporarily unavailable (when `TrackingService` throws)

*(Never guesses traffic, weather, or unrecorded causes.)*

---

## 6. Files and Classes Involved

**Production (`src/main/java/com/tomato/support/`):**
- `SupportController.java` — `POST /api/support/ask` with `@Valid` and `@PreAuthorize("hasAnyRole('CUSTOMER', 'ADMIN')")`.
- `SupportService.java` — Order existence & ownership enforcement, privacy-safe facts assembly, `delayReasons` computation, tracking outage fallback, LLM orchestration & deterministic fallback.
- `GroundedSupportResponder.java` — Deterministic intent classifier, prompt-injection/restricted-query detector, and zero-hallucination answer builder for all intents.
- `SupportLlmClient.java` — Pluggable LLM interface (`isEnabled()`, `generateGroundedAnswer(...)`).
- `OpenAiCompatibleLlmClient.java` — Java 21 `HttpClient` + Jackson OpenAI-compatible implementation (disabled by default, strict timeouts, fact validation, no secret/PII logging).
- `dto/SupportAskRequest.java` — `@NotNull UUID orderId`, `@NotBlank @Size(max = 500) String question`.
- `dto/SupportAskResponse.java` — `answer`, `grounded`, `responseMode` (`"grounded-fallback"` or `"llm"`), `questionIntent`, `facts`.
- `dto/SupportFactsResponse.java` — Privacy-safe snapshot record + nested `TransitionFact` (omits `customerId`, `ownerUserId`, `assignedRiderId`, `changedByUserId`, emails, password hashes, delivery address, and payment secrets).
- `package-info.java` — Package documentation.

**Tests (`src/test/java/com/tomato/support/`):**
- `GroundedSupportResponderTest.java` (`5` tests)
- `OpenAiCompatibleLlmClientTest.java` (`4` tests)
- `SupportServiceTest.java` (`4` tests)
- `SupportSecurityWebMvcTest.java` (`3` tests)
- `SupportIntegrationTest.java` (`1` real PostgreSQL + Redis integration test)

---

## 7. Important Methods and Their Responsibilities

- `SupportController.ask(SupportAskRequest)`: Resolves authenticated user via `SecurityUtils.getCurrentUser()` and delegates to `SupportService.ask(...)`.
- `SupportService.ask(SupportAskRequest, TomatoUserDetails)`: Verifies order existence (`404`) and ownership (`403`) **before** loading any other table or Redis key; builds `SupportFactsResponse`; classifies intent; skips LLM on restricted/unsupported queries; falls back to `GroundedSupportResponder` whenever LLM is disabled, fails, or fails validation.
- `SupportService.buildFacts(Order)`: Reuses `RestaurantRepository`, `TrackingService.buildSnapshot(...)` (caught cleanly on `RuntimeException`), `DispatchJobRepository`, `DispatchOfferRepository`, and `OrderStatusHistoryRepository`.
- `GroundedSupportResponder.classifyIntent(String)`: Maps normalized customer questions to `ORDER_STATUS`, `LOCATION`, `ETA`, `DELAY`, `PAYMENT`, `CANCELLATION`, `HISTORY`, or `UNSUPPORTED`.
- `GroundedSupportResponder.buildAnswer(String, String, SupportFactsResponse)`: Produces null-safe, factual answers without inventing ETAs, locations, or excuses.
- `OpenAiCompatibleLlmClient.isEnabled()`: Returns `true` only when `providerType` is `openai` or `openai-compatible` and `apiKey`, `baseUrl` (valid `http`/`https`, no credentials/fragment), and `model` are all non-blank.
- `OpenAiCompatibleLlmClient.isValidGroundedAnswer(String, SupportFactsResponse)`: Rejects empty/oversized text, secret/prompt-leak markers, foreign UUIDs, unsupported uppercase `OrderStatus`/`PaymentStatus` tokens, invented coordinates when location is null, and invented or mismatched ETA minutes.

---

## 8. API Request and Response Examples

**Endpoint:** `POST /api/support/ask` (`Authorization: Bearer <JWT>`, roles: owning `CUSTOMER` or `ADMIN`)

**Request:**
```json
{
  "orderId": "4464add0-29c0-4ceb-8485-b17b4a400606",
  "question": "Why is my delivery late?"
}
```

**Response (`200 OK`):**
```json
{
  "answer": "Based on live backend records for order 4464add0-29c0-4ceb-8485-b17b4a400606 (status: PLACED), the following factual issue(s) were found: Payment is still PENDING.",
  "grounded": true,
  "responseMode": "grounded-fallback",
  "questionIntent": "DELAY",
  "facts": {
    "orderId": "4464add0-29c0-4ceb-8485-b17b4a400606",
    "restaurantName": "M7 Live Bistro",
    "orderStatus": "PLACED",
    "paymentStatus": "PENDING",
    "orderTotal": 500.00,
    "orderCreatedAt": "2026-12-24T17:00:41.618722Z",
    "riderAssigned": false,
    "riderLocation": null,
    "riderOnline": null,
    "trackingAvailable": false,
    "estimatedArrivalMinutes": null,
    "estimatedArrivalAt": null,
    "trackingMessage": "Order placed; waiting for restaurant confirmation",
    "dispatchStatus": null,
    "dispatchAttempts": 0,
    "pendingOfferCount": 0,
    "rejectedOfferCount": 0,
    "expiredOfferCount": 0,
    "cancellationReason": null,
    "cancelledByRole": null,
    "delayReasons": ["Payment is still PENDING"],
    "recentTransitions": [
      {
        "fromStatus": null,
        "toStatus": "PLACED",
        "changedByRole": "CUSTOMER",
        "reason": "Order placed",
        "occurredAt": "2026-12-24T17:00:41.620747Z"
      }
    ],
    "lastUpdatedAt": "2026-12-24T17:00:41.618722Z"
  }
}
```

---

## 9. Database Tables & Redis Keys Involved

- **PostgreSQL (read-only):** `orders`, `restaurants`, `order_status_history`, `dispatch_jobs`, `dispatch_offers`, `riders` (via `TrackingService`). No new Flyway migration was needed (`V1`–`V4` unchanged).
- **Redis (read-only via M5 `TrackingService`):** `riders:geo`, `rider:heartbeat:{riderId}`.

---

## 10. How the Implementation Works Step by Step

1. `SupportController` validates `SupportAskRequest` and enforces `CUSTOMER`/`ADMIN` roles via `@PreAuthorize`.
2. `SupportService` fetches `orders` by `request.orderId` and throws `404` if missing or `403` if caller is neither `ADMIN` nor the owning `CUSTOMER` — before loading any other table or Redis key.
3. It loads the restaurant name, tracking snapshot (`TrackingService.buildSnapshot`), dispatch job/offers, and up to `20` most recent `order_status_history` rows (omitting `changedByUserId`).
4. It computes factual `delayReasons` (sanitizing any UUIDs in `dispatch_jobs.last_error`).
5. `GroundedSupportResponder` classifies the question and detects restricted/prompt-injection queries.
6. Only when the intent is supported, the query is safe, and `OpenAiCompatibleLlmClient.isEnabled()` is `true` does it invoke the LLM; invalid or failing responses fall back to `GroundedSupportResponder`.
7. Returns `SupportAskResponse` with `grounded: true`, `responseMode` (`"llm"` or `"grounded-fallback"`), `questionIntent`, and `facts`.

---

## 11. Why Particular Technical Decisions Were Made

- **Ownership check before data retrieval:** Prevents unauthorized callers from causing extra DB/Redis reads or probing order existence indirectly.
- **Server-side grounding + zero extra dependencies:** Java 21 `HttpClient` + existing Jackson keeps `pom.xml` lean while supporting any OpenAI-compatible provider.
- **Privacy by construction:** `SupportFactsResponse` is a dedicated allow-listed DTO record with no emails, user UUIDs, password hashes, tokens, delivery street addresses, or webhook secrets.
- **Fail-safe degradation:** Both Redis/tracking outages and LLM errors degrade cleanly to `grounded-fallback` instead of throwing `500` or inventing answers.
- **No prompt-injection blast radius:** Restricted queries skip the LLM entirely, and the server only ever loads the single authorized `orderId`.

---

## 12. Errors, Edge Cases & Known Limitations

- Missing/invalid JWT -> `401 Unauthorized`
- `RESTAURANT`, `RIDER`, or non-owning `CUSTOMER` -> `403 Forbidden`
- Non-existent `orderId` -> `404 Not Found`
- Missing `orderId`, blank question, question `> 500` chars, or malformed JSON -> `400 Bad Request`
- No rider assigned / rider offline / tracking unavailable -> honestly states unavailable with `estimatedArrivalMinutes: null`
- **Known limitations:**
  - Intent classification and restricted-pattern detection are deterministic keyword/phrase rules (may miss paraphrased or non-English phrasing).
  - Real external OpenAI-compatible API calls were tested against a local `com.sun.net.httpserver.HttpServer` and mocked `HttpClient` (no live paid API key used in automated tests).
  - Delay thresholds (`10` min `PLACED`, `20` min `ACCEPTED`) are constants in `SupportService`.

---

## 13. Tests and Their Results

**Executed `2026-12-24` (JDK `21.0.13.1`, Maven `3.9.16`, Spring Boot `3.4.5`):**
- Full suite (`mvn test`): **`180/180` passed, `0` failures, `0` errors, `0` skipped** (`BUILD SUCCESS`, `56.211 s`) across `42` test classes.
- M7 tests (`17/17` passed):
  - `GroundedSupportResponderTest` — `5/5` (`0.015 s`)
  - `OpenAiCompatibleLlmClientTest` — `4/4` (`0.387 s`)
  - `SupportServiceTest` — `4/4` (`0.211 s`)
  - `SupportSecurityWebMvcTest` — `3/3` (`0.658 s`)
  - `SupportIntegrationTest` — `1/1` (`2.914 s`, real PostgreSQL + Redis)
- Packaging (`mvn package -DskipTests`): **`BUILD SUCCESS` (`10.459 s`)**.
- Live HTTP verification on port `8081`: **`32/32` passed, `0` failed** (covering `401`/`400`/`403`/`404`, all intents, prompt injection, privacy check, `ADMIN` access, signed M6 webhook updating support payment facts from `PENDING` to `SUCCEEDED`, and Flyway `V1`–`V4` intact).

---

## 14. Real-World Example

Customer asks *"Why is my delivery late?"* for an order waiting on a rider. The backend reads `orders`, `dispatch_jobs`, and `dispatch_offers`, sees that `1` offer was rejected and `1` expired while dispatch is retrying, and returns those **exact factual records** alongside `facts` — zero invented weather or traffic excuses.
