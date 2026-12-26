# Detailed API Specification

## Family Camp Booking System

| Field | Value |
|---|---|
| Document | 10-API-SPECIFICATION.md |
| Version | 1.0 |
| Status | Technical design proposal for review |
| Base path | `/api/v1` |
| Event | 15–17 January 2027 |
| Time zone | Asia/Kolkata (IST) |
| Payment provider | Razorpay |

## 1. API principles

- JSON REST API over HTTPS.
- Backend is authoritative for validation, pricing, inventory, booking status and payment state.
- Use ISO 8601 date strings (`YYYY-MM-DD`) for camp dates and timestamps with timezone offsets for event timestamps.
- Use integer paise for every money value. Example: ₹500 = `50000`.
- Use opaque booking references for public display; do not expose sequential database IDs.
- Use consistent error envelopes and stable machine-readable error codes.
- Validate all request data server-side. Frontend validation is for usability only.
- Apply request size limits, rate limits and idempotency to public booking/payment endpoints.
- Do not log full mobile numbers, email addresses, payment secrets or full webhook payloads in general application logs.

### 1.1 Base URLs

- Public/admin API: `https://<api-host>/api/v1`
- Razorpay webhook: `https://<api-host>/api/v1/webhooks/razorpay`

Actual hostnames and CORS allowlist are deployment configuration, not hardcoded API values.

### 1.2 Standard response envelope

Success:

```json
{
  "success": true,
  "data": {},
  "meta": {"requestId": "req_..."}
}
```

Error:

```json
{
  "success": false,
  "error": {
    "code": "VALIDATION_ERROR",
    "message": "Please correct the highlighted fields.",
    "fieldErrors": {"participants[0].age": "Age must be zero or greater."}
  },
  "meta": {"requestId": "req_..."}
}
```

Do not return stack traces, SQL details, secrets or internal provider payloads.

## 2. Authentication and access model

| API group | Authentication |
|---|---|
| Public event/configuration | None |
| Public booking creation/quote | None; rate limited |
| Public mobile lookup | None; exact mobile number only, rate limited; no OTP |
| Razorpay webhook | Razorpay signature verification |
| Admin APIs | Authenticated admin session/token and role/permission checks |

The public mobile lookup is intentionally not authentication. Anyone who knows the mobile number may retrieve the explicitly approved fields. Add strict rate limits, abuse detection, generic no-result responses, CAPTCHA/challenge only if abuse warrants it, and avoid returning email, full phone number, payment IDs or unrelated personal fields.

Admin authentication must use securely hashed passwords, HTTPS, short-lived access credentials, refresh/session revocation and login throttling. MFA can be considered but is not a current participant requirement.

## 3. Public APIs

### 3.1 Get public camp configuration

`GET /public/camp`

Returns event dates, registration state, languages, allowed attendance dates, accommodation nights and public help/contact details. Do not return admin-only inventory details or secrets.

Example response:

```json
{
  "success": true,
  "data": {
    "eventName": "Family Camp",
    "eventDates": ["2027-01-15", "2027-01-16", "2027-01-17"],
    "registrationOpensAt": "2026-12-26T00:00:00+05:30",
    "registrationClosesAt": null,
    "registrationOpen": true,
    "attendanceDates": ["2027-01-15", "2027-01-16", "2027-01-17"],
    "accommodationNights": ["2027-01-15", "2027-01-16"],
    "languages": ["en", "ta"],
    "currency": "INR"
  }
}
```

`registrationClosesAt` is the configured closing minute, default 15 January 2027 23:59 IST (confirmed 22 Dec 2026); submissions are accepted until the end of that minute. It is admin-configurable; enforce the configured value in IST.

### 3.2 Get public pricing summary

`GET /public/pricing`

Returns participant registration fees and accommodation rates/subsidies for display. This endpoint is informational. The backend recalculates every quote and booking independently.

Example:

```json
{
  "success": true,
  "data": {
    "currency": "INR",
    "registration": {"CHILD": 10000, "ADULT": 20000},
    "accommodation": {
      "BED": {"grossPerNight": 30000, "subsidyPerNight": 15000, "participantPerNight": 15000},
      "MAT": {"grossPerNight": 10000, "subsidyPerNight": 10000, "participantPerNight": 0}
    }
  }
}
```

### 3.3 Create a booking quote

`POST /public/booking-quotes`

Calculates the current total without creating a reservation. Quote expiry is short and informational; inventory is not held by a quote.

Request:

```json
{
  "primaryMobile": "+919876543210",
  "confirmMobile": "+919876543210",
  "email": "optional@example.com",
  "preferredLanguage": "en",
  "participants": [
    {
      "fullName": "Example Participant",
      "age": 30,
      "genderCode": "<configured-code>",
      "churchName": "Example Church",
      "place": "Madurai",
      "attendanceDates": ["2027-01-15", "2027-01-16", "2027-01-17"],
      "needsAccommodation": true,
      "accommodation": [
        {"nightDate": "2027-01-15", "type": "BED"},
        {"nightDate": "2027-01-16", "type": "BED"}
      ],
      "accommodationPreference": null,
      "additionalMobile": null
    }
  ]
}
```

Validation:

- `primaryMobile` and `confirmMobile` must match after normalization. This is typo confirmation only; it does not prove ownership.
- Email is optional and must be valid if supplied.
- At least one participant is required.
- Each participant must have a nonblank name, integer age >= 0, configured gender code, church name, place and at least one valid attendance date.
- Age 0–12 maps to CHILD; age 13+ maps to ADULT.
- Attendance dates must be from the three camp dates.
- If `needsAccommodation=false`, accommodation list must be empty.
- If `needsAccommodation=true`, one or both allowed nights must be selected, with exactly one type per night.
- Accommodation nights are not inferred from attendance dates.

Example response:

```json
{
  "success": true,
  "data": {
    "quoteId": "q_opaque",
    "expiresAt": "2026-12-26T10:05:00+05:30",
    "currency": "INR",
    "grossTotal": 80000,
    "subsidyTotal": 30000,
    "payableTotal": 50000,
    "participants": [
      {
        "participantIndex": 0,
        "ageCategory": "ADULT",
        "registrationFee": 20000,
        "accommodationGross": 60000,
        "accommodationSubsidy": 30000,
        "participantPayable": 50000
      }
    ],
    "inventoryAvailability": "INDICATIVE_ONLY"
  }
}
```

The example shows one adult choosing a bed for two nights. Quote values are recalculated at booking creation; do not trust a client-supplied amount.

**V13 (approved 26 Dec 2026): subsidy choice and gift offering.** `POST /public/booking-quotes` and `POST /public/bookings` accept two optional fields:
- `subsidyOptOut` (boolean, default `false`): pay the full accommodation amount. It is ignored without accommodation.
- `giftPaise` (integer paise, default 0).

A negative, decimal, non-numeric or over-ceiling gift returns `400 VALIDATION_ERROR` with `fieldErrors.giftPaise`. The gift is the only amount the client sends, and the backend validates it.

The quote response adds:
- `subsidyOptOut`: as applied.
- `subsidyWaived`.
- `subsidyAvailable`: the difference between the two choices.
- `accommodationNet`.
- `giftAmount`.
- `feesTotal`: registration + accommodation net.

Then `payableTotal = feesTotal + giftAmount`. Participant quotes add `accommodationSubsidyWaived`, and charge lines add `subsidyWaived`. The idempotency key covers both fields, because the request hash is taken over the whole body. The checkout `amount` and the Razorpay order equal the backend payable.

Admin side:
- `PATCH /admin/bookings/{ref}` and `/changes/preview` accept the same two fields; `null` keeps the current value.
- Booking detail `totals` adds `subsidyOptOut`, `subsidyWaived`, `accommodationNet`, `gift` and `feesTotal`.
- Dashboard `money` adds `fullPaymentBookings`, `subsidyWaived` and `giftOfferings` (paid bookings only).

Public lookup does not show the gift.

### 3.4 Create booking and five-minute hold

`POST /public/bookings`

Headers:

- `Idempotency-Key: <random-client-generated-key>` — required for safe retries.

Request body: same participant/contact structure as booking quote, plus optional `quoteId`. Client must not submit a payable amount as an authoritative value.

Backend actions:

1. Validate registration is open.
2. Validate fields and dates.
3. Recalculate prices using the locked published pricing version.
4. Atomically reserve requested aggregate inventory by night and type.
5. Create booking and participants with price snapshots.
6. Create a five-minute reservation hold.
7. Create Razorpay order for exact payable total.
8. Return booking reference and Razorpay checkout details.

Example response:

```json
{
  "success": true,
  "data": {
    "bookingReference": "FC27-7K4M9P",
    "bookingStatus": "PENDING_PAYMENT",
    "paymentStatus": "PENDING",
    "inventoryHoldExpiresAt": "2026-12-26T10:05:00+05:30",
    "amount": 50000,
    "currency": "INR",
    "razorpay": {
      "keyId": "rzp_live_public_key",
      "orderId": "order_provider_id"
    }
  }
}
```

The Razorpay Key ID is public by design; the Key Secret must never be returned.

If no accommodation is selected by any participant, no accommodation hold is created and `inventoryHoldExpiresAt` is null. Full registration payment is still required. Do not automatically apply the five-minute inventory expiry to a no-accommodation booking; payment-order validity follows the gateway/order configuration.

### 3.5 Verify Razorpay checkout result

`POST /public/payments/razorpay/verify`

Request:

```json
{
  "bookingReference": "FC27-7K4M9P",
  "razorpayOrderId": "order_provider_id",
  "razorpayPaymentId": "pay_provider_id",
  "razorpaySignature": "provider_signature"
}
```

Backend must validate the checkout signature using the server-side secret and independently verify the order/payment state with Razorpay where appropriate. Confirm amount, currency, order association and capture state. This endpoint must be idempotent.

Response may be `CONFIRMED`, `PAYMENT_PENDING` or `PAYMENT_REVIEW`. Do not confirm solely because the browser says payment succeeded.

### 3.6 Public booking lookup by mobile number

`POST /public/bookings/lookup`

Request:

```json
{"mobile": "+919876543210"}
```

Response returns all bookings associated with that normalized number, limited to approved public fields:

```json
{
  "success": true,
  "data": {
    "bookings": [
      {
        "bookingReference": "FC27-7K4M9P",
        "bookingStatus": "CONFIRMED",
        "paymentStatus": "SUCCESS",
        "participants": [
          {
            "name": "Example Participant",
            "church": "Example Church",
            "place": "Madurai",
            "accommodation": [
              {"nightDate": "2027-01-15", "type": "BED", "building": "Block A", "floor": "First Floor", "room": "A-101", "allocationStatus": "ALLOCATED"}
            ]
          }
        ]
      }
    ]
  }
}
```

If no room has been assigned, return `allocationStatus: "AWAITING_ALLOCATION"` and do not invent a room. Do not return full mobile number, email, age, gender, payment IDs, gateway payload or admin notes. Apply per-IP and per-number rate limits. Consider masking the submitted number in the UI after lookup.

No OTP is used. This endpoint is a privacy-sensitive public lookup and must be disclosed as such to the user.

### 3.7 Standalone gift offerings (V14, approved 26 Dec 2026)

These endpoints are anonymous, rate-limited per client IP hash, always available and independent of bookings. The receipt secret (`accessToken`, 43 characters) travels only in request bodies. The frontend keeps it in the URL fragment (`/gift-offering/receipt/{receiptNumber}#t=…`), so it is never sent to a server in a URL.

`POST /public/gift-offerings` (header `Idempotency-Key`, 16–64 characters [A-Za-z0-9_-])
```json
{ "amountPaise": 50000, "contributorName": null, "contributorMobile": "98765 43210", "contributorEmail": null }
```
- `200` → offering (below) with `status: PENDING` and `razorpay {keyId, orderId}`.
- `400 VALIDATION_ERROR` (`fieldErrors.amountPaise` / `contributorName` / `contributorMobile` / `contributorEmail`).
- `409 PAYMENT_ALREADY_PROCESSED`: same key, different body.
- `502 PAYMENT_PROVIDER_UNAVAILABLE`: retry with the same key.

`POST /public/gift-offerings/verify`, body `{receiptNumber, accessToken, razorpayOrderId, razorpayPaymentId, razorpaySignature}`.
- Returns the offering after server-side verification.
- An order that is not this offering's, a bad signature or a payment from another order → `422 PAYMENT_AMOUNT_MISMATCH`.
- Razorpay unreachable → `502 PAYMENT_PROVIDER_UNAVAILABLE`. The client then shows "checking", never "failed".
- Repeating the call is safe.

`POST /public/gift-offerings/status`, body `{receiptNumber, accessToken, refresh}`.
- Returns the offering. `refresh: true` asks Razorpay first (a safe check that never creates a payment).
- An unknown receipt or a wrong token → `404 NOT_FOUND`; the response does not reveal which one was wrong.

**Offering response fields**
- `receiptNumber`, `accessToken`, `amountPaise`, `currency`.
- `status`: PENDING | SUCCESSFUL | FAILED | NOT_COMPLETED | REFUNDED | PARTIALLY_REFUNDED.
- `razorpay`: only while the offering can still be paid.
- `receipt`: only when SUCCESSFUL or partially refunded, built from persisted data. Fields: `eventName`, `receiptNumber`, contributor name/mobile/email (null when not given), `amountPaise`, `paidAt` (IST offset), `paymentReference`, `refundedPaise`.

## 4. Admin APIs

All `/admin/**` endpoints require admin authentication and authorization. Use pagination for list endpoints and record audit events for mutations.

### 4.1 Admin authentication

| Method | Endpoint | Purpose |
|---|---|---|
| POST | `/admin/auth/login` | Authenticate admin |
| POST | `/admin/auth/refresh` | Refresh admin session/token if refresh-token model is used |
| POST | `/admin/auth/logout` | Revoke current session/refresh token |
| GET | `/admin/auth/me` | Current admin identity and permissions |

Never expose admin login or token details through public endpoints.

### 4.2 Dashboard and bookings

| Method | Endpoint | Purpose |
|---|---|---|
| GET | `/admin/dashboard/summary` | Booking, participant, payment and accommodation KPIs |
| GET | `/admin/bookings` | Search/filter/paginate bookings |
| GET | `/admin/bookings/{reference}` | Full booking details |
| PATCH | `/admin/bookings/{reference}` | Admin-only correction; reason required |
| POST | `/admin/bookings/{reference}/cancel` | Cancel booking or selected participants; reason required |
| GET | `/admin/bookings/{reference}/audit` | Booking change history |

Suggested filters: booking status, payment status, registration date range, participant name, mobile, church, accommodation type, night and allocation status.

When a paid booking is modified, the API must not silently change the amount collected. It must return a financial impact preview and require an explicit admin decision: collect additional payment using an approved workflow, record a manual refund/credit, or reject the change. This policy remains a stakeholder decision.

### 4.3 Participant management

| Method | Endpoint | Purpose |
|---|---|---|
| GET | `/admin/participants` | Search participants |
| GET | `/admin/participants/{id}` | Participant details |
| PATCH | `/admin/participants/{id}` | Admin correction with reason/audit |
| GET | `/admin/participants/{id}/accommodation` | Requested nights and current allocation |

### 4.4 Inventory and room hierarchy

| Method | Endpoint | Purpose |
|---|---|---|
| GET | `/admin/inventory/summary` | Availability by night and type |
| GET/POST | `/admin/buildings` | List/create buildings |
| PATCH | `/admin/buildings/{id}` | Update/disable building |
| GET/POST | `/admin/buildings/{id}/floors` | List/create floors |
| PATCH | `/admin/floors/{id}` | Update/disable floor |
| GET/POST | `/admin/floors/{id}/rooms` | List/create rooms |
| GET/PATCH | `/admin/rooms/{id}` | View/update room settings |
| PUT | `/admin/rooms/{id}/night-capacity` | Configure per-night bed/mat capacity |
| GET | `/admin/rooms/{id}/allocations` | View room occupants by night |

Room capacity update validation: bed capacity + mat capacity must not exceed shared physical capacity for each night. Do not permit capacity reduction below current allocated/committed quantities.

### 4.5 Manual room allocation

| Method | Endpoint | Purpose |
|---|---|---|
| GET | `/admin/accommodation/unallocated` | Paid participants awaiting room assignment |
| GET | `/admin/accommodation/allocations` | Search allocations by night, room, gender or type |
| POST | `/admin/accommodation/allocations` | Assign participant to room/night |
| PATCH | `/admin/accommodation/allocations/{id}` | Reassign/change room or type with validation |
| DELETE | `/admin/accommodation/allocations/{id}` | Remove allocation with reason |

Create allocation request:

```json
{
  "participantId": 123,
  "nightDate": "2027-01-15",
  "roomId": 45,
  "accommodationType": "BED",
  "reason": "Initial room allocation"
}
```

The backend must verify that the participant has paid for that night/type, the room is active, the room's gender policy permits the assignment (or an authorised exception is recorded), type-specific stock is available, and shared room capacity is not exceeded. Allocation is always per participant per night; a two-night stay may be assigned to different rooms if the organiser allows it.

### 4.6 Pricing and camp settings

| Method | Endpoint | Purpose |
|---|---|---|
| GET | `/admin/settings/camp` | View camp/registration settings |
| PATCH | `/admin/settings/camp` | Update permitted pre-launch settings |
| GET | `/admin/pricing` | View pricing version/rules |
| PUT | `/admin/pricing/draft` | Configure draft prices before launch |
| POST | `/admin/pricing/publish-lock` | Validate, publish and permanently lock prices |

After `publish-lock`, all price mutation endpoints must return `PRICING_LOCKED`. The lock must be enforced in the service/domain layer and database permissions where practical, not only in the admin UI.

### 4.7 Payments and refunds

| Method | Endpoint | Purpose |
|---|---|---|
| GET | `/admin/payments` | Search payment orders/transactions |
| GET | `/admin/payments/{id}` | Payment details and verification history |
| POST | `/admin/payments/{id}/reconcile` | Recheck payment with Razorpay and repair local state idempotently |
| GET | `/admin/refunds` | List manual refund records |
| POST | `/admin/bookings/{reference}/refund-records` | Record refund processed manually by admin |
| PATCH | `/admin/refund-records/{id}` | Update refund status/reference with audit |

Manual refund record request:

```json
{
  "paymentTransactionId": 987,
  "amount": 20000,
  "refundMethod": "RAZORPAY_DASHBOARD",
  "externalReference": "rfnd_or_bank_reference",
  "status": "PROCESSED",
  "reason": "Approved cancellation of one participant",
  "processedAt": "2027-01-10T12:30:00+05:30"
}
```

The app records the refund; it does not automatically initiate it in Razorpay under the current requirement. Validate the cumulative processed refund amount against the captured transaction amount.

### 4.8 Reports and exports

| Method | Endpoint | Purpose |
|---|---|---|
| GET | `/admin/reports/registrations` | Participant registration export |
| GET | `/admin/reports/attendance` | Attendance-date totals |
| GET | `/admin/reports/accommodation` | Bed/mat demand and room allocations by night |
| GET | `/admin/reports/payments` | Captured, failed, pending and refunded totals |
| GET | `/admin/reports/subsidies` | MGH subsidy totals |
| GET | `/admin/reports/churches` | Church/place summary |
| GET | `/admin/reports/export` | CSV/XLSX export for selected report/filter |

Restrict exports to authorised admins and log export activity.

### 4.x Standalone gift offerings (V14)

- `GET /admin/gift-offerings` returns a page `{items[], page, size, total, summary{successfulCount, collectedPaise, refundedPaise, netPaise}}`.
  - Query parameters: `q`, `status`, `from`, `to` (IST dates), `sort` = date|receipt|name|amount|status, `direction` = asc|desc, `page`, `size` ≤ 100.
  - Each item has: id, receipt, contributor fields, amount, refunded, display status, payment reference, `paidAt`, `createdAt` (IST offsets).
- `GET /admin/gift-offerings/{id}` returns the detail: order and payment ids, payment and refund status, `verifiedVia`, payment attempts, refunds (with admin), email receipt rows and `version`.
- `POST /admin/gift-offerings/{id}/refunds`, body `{version, amountPaise, method, externalReference, reason}`.
  - Stale version → `409 CONCURRENT_MODIFICATION`.
  - Offering not paid → `409 INVALID_STATE_TRANSITION`.
  - Amount above the remainder, or a blank reason → `400 VALIDATION_ERROR`.
  - Audited.
- Report `GET /admin/reports/gifts` and export `GET /admin/reports/export?report=gifts&format=csv|xlsx`, with `from`/`to`/`q`. See docs/12 §3.10.
- Dashboard `money` adds `standaloneGiftCount` and `standaloneGiftNet`. They are not part of `netCollections`, which stays booking-only.

## 5. Razorpay webhook

`POST /webhooks/razorpay`

The endpoint must:

1. Read the exact raw request body.
2. Verify `X-Razorpay-Signature` using the configured webhook secret.
3. Reject invalid signatures with an appropriate non-success response; do not process event data.
4. Persist the event/idempotency marker before side effects.
5. Handle relevant payment/order events according to the configured Razorpay account and current provider documentation (for example, payment captured/failed and order paid events where enabled).
6. Match the Razorpay order/payment to the local payment order.
7. Verify amount, currency and booking association.
8. Process event idempotently; duplicate delivery must not double-confirm or double-convert inventory.
9. Return promptly; enqueue slower email/report tasks after commit.

Do not assume webhook delivery order. A late `failed` event must not downgrade an already verified captured payment. Reconciliation against Razorpay is the final recovery path for missing/out-of-order events.

## 6. Inventory reservation and expiration

### 6.1 Hold creation

A booking creation request reserves requested quantities by accommodation type and night. Hold expiry is exactly five minutes from successful reservation creation. Return `inventoryHoldExpiresAt` to the client when accommodation is requested and show a visible countdown. If the booking has no accommodation, return `inventoryHoldExpiresAt: null`; the five-minute inventory hold does not apply because no inventory is being reserved.

### 6.2 Expiration

A scheduled job should expire active holds. Additionally, every new reservation attempt must synchronously release any expired holds affecting the requested inventory before checking availability. Release is idempotent.

### 6.3 Payment after expiry

If Razorpay confirms a successful payment after the hold has expired:

- Record the verified payment.
- Mark booking `PAYMENT_REVIEW` (or equivalent) if inventory cannot safely be recommitted.
- Do not create an allocation beyond capacity.
- Notify admin queue.
- Resolve with available accommodation, approved alternative or manually processed refund according to organiser policy.

## 7. Error codes

| HTTP | Code | Meaning |
|---:|---|---|
| 400 | `VALIDATION_ERROR` | Invalid request fields |
| 400 | `MOBILE_MISMATCH` | Re-entered mobile does not match |
| 401 | `ADMIN_UNAUTHENTICATED` | Admin authentication required/invalid |
| 403 | `FORBIDDEN` | Admin lacks permission |
| 404 | `NOT_FOUND` | Resource unavailable; use generic public response for lookup |
| 409 | `REGISTRATION_CLOSED` | Registration not open |
| 409 | `INVENTORY_UNAVAILABLE` | Requested inventory unavailable |
| 409 | `HOLD_EXPIRED` | Five-minute hold expired |
| 409 | `PRICING_LOCKED` | Attempt to change published prices |
| 409 | `PAYMENT_ALREADY_PROCESSED` | Idempotent conflict or already applied payment |
| 422 | `PAYMENT_AMOUNT_MISMATCH` | Gateway amount/currency/order mismatch |
| 429 | `RATE_LIMITED` | Too many requests |
| 502 | `PAYMENT_PROVIDER_UNAVAILABLE` | Gateway unavailable |
| 500 | `INTERNAL_ERROR` | Unexpected server error |

## 8. Idempotency requirements

- Booking creation: require `Idempotency-Key`; persist key + request hash + response mapping.
- Razorpay order creation: one active local order per booking attempt; store provider order ID.
- Payment verification/webhook: unique provider payment ID and event ID; process once.
- Hold expiry/release: status transition guarded by transaction/row lock; decrement held counters once only.
- Refund record creation: support idempotency key to avoid duplicate admin submission.
- Email sending: outbox message ID unique per booking event/recipient/template version.

## 9. API security and operational requirements

- HTTPS only; strict CORS allowlist for known public/admin origins.
- Rate limit booking quote, booking create, mobile lookup and admin login.
- Use CSRF protection if admin auth uses cookies; use secure, HttpOnly, SameSite cookies where applicable.
- Store Razorpay Key Secret and webhook secret in server-side secret management/environment configuration.
- Verify webhooks using raw body and signature.
- Restrict admin APIs by permission and audit sensitive actions.
- Validate all identifiers belong to the requested booking/participant.
- Paginate and cap page sizes; never permit unbounded exports from public APIs.
- Do not expose internal database IDs or payment provider secrets in public responses.
- Maintain request IDs, structured logs and metrics without logging sensitive personal/payment data.

## 10. Open API decisions

Before implementation, confirm admin roles, exact gender codes, registration closing time, late-payment resolution, manual refund policy, admin post-payment adjustment workflow, email event triggers, and data retention. API payloads should use configurable gender codes until the organiser approves the final list.
