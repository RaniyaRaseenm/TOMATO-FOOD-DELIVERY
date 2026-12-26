# 10 — Module M6: Payment Webhook Verification

> **Status:** **Implemented and Verified** — Maven build (`BUILD SUCCESS`), **`163/163`** tests passed (`148` M1–M5 + `15` new M6 unit, WebMvc, and real PostgreSQL concurrency tests), Flyway **`V4`** applied (`1:true, 2:true, 3:true, 4:true`), and **`20/20`** live HTTP/DB/concurrency checks verified on port `8081` *(script compared `1:t` vs `1:true`; actual output was `1:true\n2:true\n3:true\n4:true`)*.
> **PDF Priority:** High | **Estimated Marks Category:** `Payment` (**10 marks**)

---

## 1. Purpose

Securely accept payment confirmation callbacks (**webhooks**) from an external payment provider, prove they are **authentic** (HMAC-SHA256), **fresh** (replay timestamp window), **processed exactly once** (idempotent), never downgrade a `SUCCEEDED` payment, and unlock order acceptance (`PLACED -> ACCEPTED`) only after confirmed payment.

---

## 2. Requirements from the PDF (p. 6)

- Payment provider sends a **signed webhook**.
- Verify **HMAC-SHA256 signature** against exact raw request bytes (constant-time).
- **Reject forged requests** (`401 Unauthorized`).
- **Reject replayed requests** (expired/future timestamp → `401`; duplicate `event_id` → idempotent `200 OK` without reprocessing).
- **Process each successful payment only once** (per-order lock + `UNIQUE (event_id)` + `UNIQUE (provider_payment_id)` + `V4` partial unique index `ux_payments_one_succeeded_per_order`).
- **Only accept the order after successful payment** (M2 `OrderService`, M4 `DispatchEngine` / `DispatchOfferService`).

---

## 3. Verified Workflow

```mermaid
flowchart TD
    Req["POST /api/payments/webhook\n(raw byte[] + X-Webhook-Event-Id\n+ X-Webhook-Timestamp + X-Webhook-Signature)"]
    Sec{"Secret configured &\nheaders/body present?"}
    TS{"Timestamp within\n±300s replay window?"}
    Sig{"Constant-time\nHMAC-SHA256 valid?"}
    Val{"JSON & field validation\n(eventId, eventType/status,\ncurrency=INR, amount>=0)"}
    Claim{"Atomic INSERT\nwebhook_events ON CONFLICT\n(event_id) DO NOTHING"}
    Lock["Lock orders FOR UPDATE;\nverify amount.compareTo == 0;\ncheck provider_payment_id & SUCCEEDED"]
    Apply["Save payments + update\norders.payment_status\n(never downgrade SUCCEEDED)"]
    OK["Return 200 OK"]
    Dup["Return 200 OK\n(duplicate: true, no-op)"]
    Rej401["401 Unauthorized\n(NEVER inserted in webhook_events)"]
    Rej400["400 Bad Request\n(TX rolled back)"]

    Req --> Sec
    Sec -->|No| Rej401
    Sec -->|Yes| TS
    TS -->|No| Rej401
    TS -->|Yes| Sig
    Sig -->|No| Rej401
    Sig -->|Yes| Val
    Val -->|No| Rej400
    Val -->|Yes| Claim
    Claim -->|0 rows| Dup
    Claim -->|1 row| Lock
    Lock -->|Mismatch| Rej400
    Lock -->|OK| Apply --> OK
```

---

## 4. Signature & Replay-Protection Design

Implemented in [WebhookSignatureVerifier.java](file:///C:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/payment/WebhookSignatureVerifier.java):

- **Signed payload:** `HMAC-SHA256(webhookSecret, timestampHeader + "." + exactRawBodyBytes)` encoded as lowercase 64-character hex (`[0-9a-f]{64}`).
- **Why raw `byte[]`?** Re-serializing parsed JSON alters whitespace or key order and breaks HMAC verification; signing over exact wire bytes catches even a 1-byte tampering.
- **Why include `timestampHeader` inside the MAC?** Prevents reusing an old legitimate body with a freshly spoofed timestamp header.
- **Constant-time comparison:** Uses `MessageDigest.isEqual(expectedMac, providedMac)` to prevent timing side-channel leaks.
- **Replay window:** Strictly parses Unix epoch seconds and enforces `|nowEpochSeconds - timestampSeconds| <= tomato.payment.webhook-max-age-seconds` (`300s`). Rejects stale, far-future, negative, non-numeric, and overflow values with `401`.
- **Fail closed:** Blank/missing `PAYMENT_WEBHOOK_SECRET` rejects every webhook with `401` and never logs the secret.
- **No event-ID poisoning:** Invalid/forged/expired requests fail with `401` *before* JSON parsing or DB access and are **never** inserted into `webhook_events`.

---

## 5. Files and Classes Involved

### New Migration (`V1`–`V3` untouched)
- [V4__payment_uniqueness_guard.sql](file:///C:/TOMATO-FOOD-DELIVERY/src/main/resources/db/migration/V4__payment_uniqueness_guard.sql) — creates partial unique index `ux_payments_one_succeeded_per_order ON payments (order_id) WHERE status = 'SUCCEEDED'`.

### New `com.tomato.payment` Package
- [Payment.java](file:///C:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/payment/Payment.java) & [PaymentRepository.java](file:///C:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/payment/PaymentRepository.java)
- [WebhookEvent.java](file:///C:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/payment/WebhookEvent.java), [WebhookEventStatus.java](file:///C:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/payment/WebhookEventStatus.java), & [WebhookEventRepository.java](file:///C:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/payment/WebhookEventRepository.java) (`tryClaimVerifiedEvent` with `ON CONFLICT (event_id) DO NOTHING`)
- [WebhookSignatureVerifier.java](file:///C:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/payment/WebhookSignatureVerifier.java)
- [PaymentWebhookService.java](file:///C:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/payment/PaymentWebhookService.java)
- [PaymentService.java](file:///C:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/payment/PaymentService.java)
- [PaymentController.java](file:///C:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/payment/PaymentController.java)
- DTOs: [PaymentWebhookPayload.java](file:///C:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/payment/dto/PaymentWebhookPayload.java), [PaymentWebhookResponse.java](file:///C:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/payment/dto/PaymentWebhookResponse.java), [PaymentResponse.java](file:///C:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/payment/dto/PaymentResponse.java)

### Minimal Existing-File Edits
- [SecurityConfig.java](file:///C:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/config/SecurityConfig.java) — added `/api/payments/webhook` to `permitAll()` (HMAC-authenticated; `GET /api/orders/{orderId}/payment` remains JWT-protected).
- [Order.java](file:///C:/TOMATO-FOOD-DELIVERY/src/main/java/com/tomato/order/Order.java) — added controlled `applyPaymentStatus(PaymentStatus)` that never downgrades `SUCCEEDED` or `REFUNDED` to `PENDING`/`FAILED` (nor `FAILED` to `PENDING`).

---

## 6. API Request and Response Examples

### `POST /api/payments/webhook` *(HMAC-SHA256 authenticated; no JWT)*

Headers:
```text
Content-Type: application/json
X-Webhook-Event-Id: evt_live_ok_123456
X-Webhook-Timestamp: 1798129695
X-Webhook-Signature: <64-char lowercase hex HMAC-SHA256(secret, timestamp + "." + rawBody)>
```

Request body:
```json
{
  "eventId": "evt_live_ok_123456",
  "eventType": "payment.succeeded",
  "providerPaymentId": "pay_live_ok_123456",
  "orderId": "8a4f2c11-...",
  "amount": 658.00,
  "currency": "INR",
  "status": "SUCCEEDED"
}
```

Response (`200 OK` — first processing):
```json
{
  "eventId": "evt_live_ok_123456",
  "orderId": "8a4f2c11-...",
  "providerPaymentId": "pay_live_ok_123456",
  "paymentStatus": "SUCCEEDED",
  "duplicate": false,
  "message": "Payment succeeded and recorded"
}
```

Response (`200 OK` — duplicate already-processed `event_id`):
```json
{
  "eventId": "evt_live_ok_123456",
  "orderId": "8a4f2c11-...",
  "providerPaymentId": "pay_live_ok_123456",
  "paymentStatus": "SUCCEEDED",
  "duplicate": true,
  "message": "Duplicate webhook event already processed"
}
```

### `GET /api/orders/{orderId}/payment` *(Owning `CUSTOMER`, owning `RESTAURANT`, `ADMIN`)*

Response (`200 OK`):
```json
{
  "orderId": "8a4f2c11-...",
  "orderPaymentStatus": "SUCCEEDED",
  "payments": [
    {
      "id": "...",
      "providerPaymentId": "pay_live_ok_123456",
      "amount": 658.00,
      "currency": "INR",
      "status": "SUCCEEDED",
      "paidAt": "2026-12-24T16:28:15Z",
      "createdAt": "2026-12-24T16:28:15Z"
    }
  ]
}
```

---

## 7. Database Tables & Concurrency Guarantees

- `webhook_events`: `UNIQUE (event_id)` + `INSERT ... ON CONFLICT DO NOTHING` serializes duplicate event retries atomically.
- `orders`: `findByIdForUpdate(orderId)` (`PESSIMISTIC_WRITE`) serializes competing payment events for the same order.
- `payments`: `UNIQUE (provider_payment_id)` (`V1`) prevents duplicate records for the same provider payment ID; `ux_payments_one_succeeded_per_order` (`V4`) guarantees at most one `SUCCEEDED` payment per order.
- Monetary comparisons use `BigDecimal.compareTo(...) == 0` so `658.0` and `658.00` match cleanly.
- No card numbers, CVVs, raw webhook bodies, signatures, or secrets are stored or logged.

---

## 8. Tests & Live Verification Results (`2026-12-24`)

### Full Maven Build (`C:\tools\apache-maven\bin\mvn.cmd -o -B clean package`)
- **`BUILD SUCCESS` (`01:02 min`), `163/163` tests passed (`0` failures, `0` errors, `0` skipped)** across `37` test classes.
- New M6 test classes (`15` tests):
  - `WebhookSignatureVerifierTest` (`4/4`)
  - `PaymentWebhookServiceTest` (`6/6`)
  - `PaymentSecurityWebMvcTest` (`2/2`)
  - `PaymentWebhookConcurrencyIntegrationTest` (`3/3` — real PostgreSQL: `V4` index enforcement, 5-thread duplicate `event_id`, 5-thread duplicate `provider_payment_id`, 5-thread competing `SUCCEEDED` payments, forged non-poisoning, late `FAILED` non-downgrade, and full M2 payment gate unlock)

### Live HTTP Verification on Port `8081` (`20/20` Checks Verified)
- Flyway `V1`–`V4` applied (`1:true, 2:true, 3:true, 4:true`); `ux_payments_one_succeeded_per_order` confirmed in `pg_indexes`.
- Order accept blocked (`409`) before webhook.
- Missing headers, forged signature, 1-byte tampered body, and expired timestamp (`>300s`) all returned `401`.
- Amount mismatch returned `400`.
- 5 concurrent identical signed webhooks returned `5×200` (`1` processed, `4` `duplicate: true`), leaving exactly `1` `payments` row and `1` `webhook_events` row (also proving the earlier forged webhook did not poison `event_id`).
- Sequential duplicate `event_id` returned `200` (`duplicate: true`).
- Late `FAILED` webhook did not downgrade `SUCCEEDED`.
- Restaurant accept succeeded (`200 ACCEPTED`) after valid payment webhook.
- `GET /api/orders/{id}/payment`: `401` unauthenticated, `403` wrong `CUSTOMER` / wrong `RESTAURANT` / `RIDER`, `200` owning `CUSTOMER` / owning `RESTAURANT` / `ADMIN`.
- No card details (`4111-...`) or webhook secret appeared in API responses or application logs.

---

## 9. Remaining Limitations

- Only `INR` currency and `payment.succeeded` / `payment.failed` / `payment.pending` event types are accepted (`REFUNDED` webhook workflow is deferred).
- Signature verification enforces lowercase 64-char hex without provider-specific prefixes (e.g., Stripe `t=...,v1=...` or Razorpay headers would require a provider adapter).
- Live payment webhook verification runs against a simulated HMAC-signed webhook caller rather than an external sandbox gateway.
- If `PAYMENT_WEBHOOK_SECRET` uses the local default placeholder in `.env.example` / `application.yml`, operators must override it with a strong random secret in production.
