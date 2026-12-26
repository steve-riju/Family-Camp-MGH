# Payment Gateway Integration — Razorpay

## Family Camp Booking System

## 1. Scope

Razorpay is the selected payment gateway for full online payment. The backend creates orders, verifies payment evidence, processes signed webhooks and reconciles provider state. The browser is not trusted to confirm payment. Refunds are manually executed by an authorised admin outside the application and recorded in the system; automated refund API integration is not included in the current requirement.

## 2. Payment principles

- Currency: INR.
- Amounts are integer paise in application APIs/database.
- Full payment only at initial checkout.
- Backend calculates payable amount from immutable price rules/snapshots.
- Backend creates Razorpay order; never expose key secret.
- Verify checkout signature server-side.
- Verify webhook signature using exact raw request body and configured webhook secret.
- Process webhooks idempotently and tolerate duplicate/out-of-order delivery.
- Reconcile pending/ambiguous payments through provider API.
- Do not mark a booking confirmed based only on a frontend success screen.

## 3. End-to-end sequence

1. User submits booking/review data.
2. Backend validates registration state, participants, dates, prices and inventory.
3. If accommodation is requested, backend atomically creates a five-minute inventory hold. If no accommodation is requested, no inventory hold is created.
4. Backend creates a booking and price snapshots, then creates Razorpay order for exact full payable amount.
5. Frontend receives public key identifier, order ID, amount and currency and opens Razorpay Checkout.
6. Razorpay returns checkout response to frontend.
7. Frontend submits payment ID/order ID/signature to backend verification endpoint.
8. Backend verifies signature and queries provider where necessary; it records transaction state.
9. Razorpay independently sends webhook to backend. Backend verifies signature against raw body, persists event ID and processes idempotently.
10. When full payment is verified and inventory hold is still valid, confirm booking and convert held inventory to paid-unallocated.
11. If verified payment arrives after hold expiry, set PAYMENT_REVIEW; do not overbook or silently consume inventory that may have been sold to another booking.
12. Background reconciliation resolves stale pending states and raises exceptions.

## 4. Order creation requirements

- Create orders only from backend after validating the booking and payable amount.
- Use a stable internal booking/order mapping and unique provider order ID.
- Use idempotency protection to prevent duplicate orders on request retries.
- Persist amount, currency, receipt/reference, creation time and order status.
- Never accept an amount from the browser as authoritative.
- Ensure amount sent to Razorpay exactly equals backend booking payable in paise.
- V13: that payable already includes the voluntary gift offering and the full accommodation amount when the subsidy is waived. It is still one order. The gift is validated server-side, and a capture of any other amount goes to payment review as before. The gift is never refunded, and refund caps on cancellation exclude it.
- Do not put sensitive participant data in provider receipt/notes fields; use opaque references.

### 4a. Standalone gift offering orders (V14, approved 26 Dec 2026)

This is a separate flow on the same `RazorpayGateway` and signature code. It has no booking and no booking endpoint.
- **Create.** `POST /public/gift-offerings` with an `Idempotency-Key`. The offering is persisted as `CREATING`, then the Razorpay order is created outside the database transaction. Its notes carry only `giftOfferingReceipt` and `type=standalone_gift_offering`, never contact details. The offering then becomes `PENDING`.
  - Provider failure → `CREATION_FAILED` + `502 PAYMENT_PROVIDER_UNAVAILABLE`; a retry with the same key creates the order again.
  - Same key + same body → the same offering. Same key + different body → `409`.
- **Verify.** `POST /public/gift-offerings/verify` succeeds only if:
  - the order id belongs to this offering;
  - the checkout HMAC signature is valid;
  - the payment fetched from Razorpay belongs to the same order.

  The browser callback alone never marks success.
- **Webhooks.** These use the same endpoint, signature check and `payment_webhook_event` dedupe. `RazorpayWebhookService` routes an event whose order belongs to a gift offering to `GiftPaymentService`, so gift orders never raise "unmatched payment" notifications.
- **Exactly once.** `gift_offering` is locked, then `gift_offering_payment` (one row per Razorpay payment id). Payment statuses only move forward, and a payment is applied once (`applied_at`), so a duplicate verify or webhook changes nothing.
  - A second captured payment on a paid offering is recorded as `DUPLICATE_PAYMENT`.
  - A capture of a different amount is recorded as `AMOUNT_MISMATCH`.
  - Both raise an admin notification (manual refund decision). Neither one changes the offering.
- **Failure, cancel and timeout.**
  - A failed payment marks the offering `FAILED`. The visitor may retry on the same order, and a later capture still makes it `PAID`.
  - A cancelled checkout leaves it `PENDING`.
  - A job (every 5 min) checks open offerings older than 15 min with Razorpay. Unpaid offerings become `EXPIRED` after `app.gift-offering.expire-after` (48 h). A capture that arrives later is still applied, so money is never discarded.
  - The public status endpoint can ask for the same check (`refresh=true`).
- **Counting.** Only `PAID` offerings count as collected; refunds are deducted.

## 5. Checkout verification

The verification endpoint must:
- Confirm the supplied order ID belongs to the booking.
- Verify signature with the Razorpay key secret on the server.
- Confirm amount/currency/order mapping through trusted provider data when required.
- Persist payment ID, provider status, verification timestamp and safe response metadata.
- Reject mismatched order, amount, currency or invalid signature.
- Be idempotent: repeat verification must not duplicate payment transactions or inventory conversion.
- Return a pending/review state when provider status is not conclusive.

The frontend callback is a signal to verify, not proof of success.

## 6. Webhook endpoint

Use a dedicated HTTPS endpoint. Read the raw request body before JSON transformation for signature verification. Validate the signature using the configured webhook secret. Persist provider event ID, event type, received time, signature verification outcome and processing status. Enforce unique event ID to prevent duplicate processing. Do not trust an event merely because it reached the endpoint.

Webhook event names and payload fields must be checked against the current Razorpay documentation and the merchant account's configured event subscriptions during implementation. Do not hardcode assumed event names based solely on this requirements document.

Webhook processing should be short and transactional: validate, persist event, update payment/booking/reservation state safely, then acknowledge successful processing. If asynchronous processing is used, persist the event before acknowledging and ensure retry visibility.

## 7. Payment and booking statuses

Keep payment and booking states separate. Proposed payment states include NOT_INITIATED, PENDING, SUCCESS, FAILED, REFUND_PENDING, PARTIALLY_REFUNDED and REFUNDED. Proposed booking states include PENDING_PAYMENT, CONFIRMED, CANCELLED, EXPIRED and PAYMENT_REVIEW. Reservation states include ACTIVE, CONVERTED, EXPIRED, RELEASED and PAYMENT_REVIEW. Exact transition matrix is to be implemented consistently with database/API documents.

A failed attempt does not necessarily mean the order can never succeed; retain attempt history and reconcile provider status before final release where necessary.

## 8. Late success and inventory expiry

The five-minute hold applies only to accommodation inventory. It is not a universal booking/payment timeout. A booking without accommodation has no inventory hold. If a verified payment arrives after an accommodation hold expired:
- Record the successful payment accurately.
- Do not mark accommodation as secured unless inventory is revalidated and safely available under an approved exception procedure.
- Set booking/payment review state and alert admins.
- Resolve with available alternative or manual refund according to organiser-approved policy.
- Never silently overbook.

## 9. Reconciliation

Scheduled reconciliation should identify:
- Orders pending beyond expected provider processing time.
- Local payment state inconsistent with provider state.
- Verified payment without corresponding booking transition.
- Booking marked confirmed without verified full payment.
- Amount/currency mismatches.
- Webhook delivery/processing failures.
- Late success after hold expiry.
- Duplicate payment attempts or multiple successful payments for one booking.

Admin screen must expose the exception and evidence, not provide an unrestricted “force success” button. Any manual override must require a permission, reason and audit trail.

## 10. Refund handling

Current scope: admin manually processes refund outside the application and records the refund. Capture booking/participant scope, amount, currency, reason, external method/reference, processing date, status and admin actor. Do not store card/bank credentials. Partial refunds and refund eligibility require approved policy. If a provider refund API is added later, it needs a separate scope/security review and idempotency design.

## 11. Secrets and environments

Use separate Razorpay test and live credentials. Store key secret and webhook secret in server-side environment/secret manager only. Never commit secrets, expose them to Angular, include them in logs or return them through APIs. Restrict webhook endpoint methods/body size and monitor signature failures. Rotate credentials through a documented deployment procedure.

## 12. Testing checklist

Test successful, failed, cancelled and pending checkout; invalid signature; wrong order; amount/currency mismatch; duplicate callback; duplicate webhook; webhook before callback; callback before webhook; out-of-order events; webhook retry; reconciliation; payment after hold expiry; no-accommodation payment; duplicate successful payments; email outage after success; refund record; test/live credential separation. Use Razorpay test mode and validate exact current payload contracts before production.
