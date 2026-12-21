# User Flows

## Family Camp Booking System

This document describes intended journeys, system decisions and exception paths. Flow diagrams are logical and do not replace the API contract.

## 1. Public registration overview

```mermaid
flowchart TD
 A[Open camp website] --> B[Choose English or Tamil]
 B --> C{Registration open?}
 C -- No --> D[Show closed notice and booking lookup]
 C -- Yes --> E[Enter contact mobile twice and optional details]
 E --> F[Add one or more participants]
 F --> G[Enter participant details and attendance dates]
 G --> H{Accommodation wanted?}
 H -- No --> I[No inventory hold]
 H -- Yes --> J[Choose Bed/Mat and night or nights]
 J --> K[Check live inventory and calculate quote]
 K --> L{Inventory available?}
 L -- No --> M[Explain unavailable night/type; edit choices]
 M --> J
 K -- Yes --> N[Review details, price and policies]
 I --> N
 N --> O[Create booking and server-side payment order]
 O --> P{Accommodation requested?}
 P -- Yes --> Q[Create five-minute inventory hold]
 P -- No --> R[No inventory hold]
 Q --> S[Razorpay checkout]
 R --> S
 S --> T[Backend verifies payment/webhook]
 T --> U{Verified full payment?}
 U -- Yes, hold valid --> V[Confirm booking; convert hold to paid-unallocated]
 U -- Late success/hold expired --> W[Payment review; do not overbook]
 U -- Failed/unverified --> X[Keep pending/failed; release hold when safe]
 V --> Y[Show booking result; queue optional email]
 W --> Z[Show pending review status and support instructions]
 X --> AA[Show payment pending/failed and retry/help path]
```

## 2. Contact details flow

1. User opens registration while the registration window is open.
2. User enters primary mobile and re-enters it.
3. Frontend normalises and compares entries; backend repeats validation.
4. Mismatch blocks progress and identifies the field to correct.
5. User may enter optional email and additional mobile.
6. The page explains that no OTP is sent and the mobile number is not verified.

No participant account is created. Do not represent the repeated mobile field as identity verification.

## 3. Participant entry flow

1. Add the first participant; at least one is required.
2. Enter name, age, gender, church and place.
3. Backend-derived classification is Child for 0–12 and Adult for 13+.
4. Optionally enable “same church and place” copying.
5. Allow individual overrides; warn before replacing existing values.
6. Add further participants or remove an unsubmitted participant.
7. Contact participation is not implied; if the contact attends, add them as a participant, subject to approval of this recommended rule.

## 4. Attendance and accommodation flow

For each participant:
- Select actual attendance dates from 15, 16 and 17 January.
- Select whether accommodation is needed.
- If yes, select Bed or Floor Mat and one/both overnight periods.
- Attendance and overnight choices remain independent.
- Changing accommodation choices triggers a fresh server availability/quote check.
- If a requested night/type is unavailable, explain the exact unavailable selection and allow edit; do not silently substitute another type/night.

## 5. Quote, hold and payment flow

1. Frontend submits booking details to the backend with an idempotency key.
2. Backend validates registration window, participant data, allowed dates, price version and inventory.
3. If accommodation exists, backend reserves aggregate inventory atomically for five minutes. If not, no inventory hold is created.
4. Backend stores booking and participant price snapshots and creates a Razorpay order for the full payable amount.
5. Frontend opens Razorpay Checkout using server-provided order details.
6. On browser callback, frontend submits payment identifiers/signature to backend for verification; frontend does not mark success itself.
7. Razorpay webhook is independently signature-verified and processed idempotently.
8. A verified payment converts hold quantities to paid-unallocated quantities and confirms the booking if the hold remains valid.
9. If payment succeeds after hold expiry, set payment/booking review state; never reclaim stock already committed or overbook. Admin follows approved exception policy.
10. A scheduler expires abandoned holds. No-accommodation bookings do not use the inventory hold mechanism.

## 6. Booking lookup flow

```mermaid
flowchart TD
 A[Open Find My Booking] --> B[Enter registered mobile]
 B --> C[Backend rate limit and normalise]
 C --> D{Matching booking records?}
 D -- No --> E[Generic no-result response]
 D -- Yes --> F[Return approved limited fields]
 F --> G[Show participant, church/place, payment status and accommodation]
```

No OTP or account login is used. This is a deliberately limited but still privacy-sensitive lookup. Do not reveal email, full mobile, age, gender, payment identifiers or admin-only notes. Rate-limit by IP and normalised number and monitor repeated misses.

## 7. Admin booking flow

1. Admin signs in.
2. Dashboard shows operational metrics and exceptions.
3. Admin searches a booking and opens its detail.
4. Admin reviews participants, payment state, attendance and accommodation requests.
5. If correction is needed, admin enters changes and a reason.
6. Backend previews financial/inventory impact and validates state transition.
7. Post-payment financial changes are blocked until an approved collection/refund/credit workflow is configured.
8. Successful changes create audit records and optional email notification.

## 8. Manual room allocation flow

```mermaid
flowchart TD
 A[Open unallocated paid accommodation queue] --> B[Select participant and night]
 B --> C[Show eligible rooms and current stock]
 C --> D[Admin selects room]
 D --> E[Backend validates gender policy]
 E --> F[Validate room type stock]
 F --> G[Validate shared physical capacity]
 G --> H{All checks pass?}
 H -- No --> I[Reject with actionable reason]
 H -- Yes --> J[Save allocation transactionally]
 J --> K[Update inventory and audit log]
 K --> L[Show allocation in portal]
```

A participant staying both nights may require one allocation for each night. Whether the same participant may move rooms between nights is pending approval; recommended design supports independent nightly allocations.

## 9. Admin cancellation and manual refund flow

1. Admin opens booking/participant and selects cancellation.
2. System displays policy status and affected participants, accommodation nights and amounts.
3. Admin supplies reason and confirms.
4. System applies only approved cancellation rules and releases eligible inventory.
5. Finance/admin executes any refund manually outside the application.
6. Admin records refund amount, date, method/reference and operator in the system.
7. System updates refund/payment/booking status and audit trail; optional email is queued.

Do not implement refund eligibility or pro-rata formulas until organiser policy is approved.

## 10. Exception journeys

- **Duplicate submit:** idempotency key returns the existing booking/order result rather than creating duplicates.
- **Hold expires before payment:** release inventory; if later verified success arrives, move to review and do not overbook.
- **Webhook arrives before browser callback:** webhook is authoritative; later callback must be idempotent.
- **Duplicate/out-of-order webhook:** persist event identity and apply valid state transitions once.
- **Email provider unavailable:** booking/payment remains valid; outbox retries and exposes delivery status to admins.
- **Accommodation sold out:** allow no-accommodation registration only if organiser enables it; do not assume this policy without approval.
- **Registration closes during checkout:** define a checkout grace rule before launch. Existing valid booking/hold should be handled consistently; this policy needs explicit implementation approval.
