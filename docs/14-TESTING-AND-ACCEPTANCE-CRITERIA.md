# Testing and Acceptance Criteria

## Family Camp Booking System

## 1. Purpose

Define V1 verification activities and measurable acceptance conditions. Test against approved requirements and the final signed-off open-question decisions. An unresolved policy cannot be considered passed merely because software behaviour was guessed.

## 2. Test levels

- Unit tests: pricing, age classification, state transitions, date rules, normalisation and permission checks.
- Integration tests: database transactions, inventory locking, Razorpay adapters, email outbox and scheduled jobs.
- API tests: validation, idempotency, response fields, authorisation and error handling.
- UI tests: responsive public/admin journeys, English/Tamil parity and accessibility.
- End-to-end tests: booking through payment verification, lookup and manual room allocation.
- Security tests: public lookup abuse, admin auth, access control, input handling and secret exposure.
- Performance/concurrency tests: simultaneous checkout/inventory requests and peak lookup/registration load.
- UAT: organiser validates business rules, copy, pricing, room workflow and reports.

## 3. Functional acceptance criteria

### Registration and participant data
- Registration is accepted only within configured opening/closing timestamps in IST; API rejects closed-window requests even if UI is stale.
- One booking can contain multiple participants; at least one is required.
- Primary mobile and confirmation are normalised and must match; no OTP is sent.
- Optional email/additional mobile accept valid formats and may be blank.
- Required participant fields are enforced.
- Age 0 and 12 classify as Child; age 13 classifies as Adult; negative/fractional age is rejected.
- Shared church/place copy applies as specified, while individual overrides remain possible.
- Attendance allows actual dates 15, 16 and 17 January and stores participant-level selections.
- Registration price remains unchanged regardless of selected attendance days.

### Accommodation and pricing
- Accommodation is optional for each participant.
- Only nights 15 January and 16 January can be selected.
- Attendance selection does not auto-select nights and vice versa.
- Bed/Mat gross, subsidy and net values match the approved price table.
- Adult/Child registration rates are correct.
- Backend recalculates totals; tampering with frontend totals has no effect.
- All money calculations use integer paise.
- Booking and line-item price snapshots remain unchanged if test configuration is later altered in a non-production test environment.
- No-accommodation bookings create no inventory hold.

### Inventory
- A booking with accommodation receives a five-minute hold, with expiry calculated from server time.
- Simultaneous requests cannot reserve more than available stock.
- Expired holds release stock once only.
- Successful verified payment within hold converts held to paid-unallocated.
- Manual allocation validates night, type stock, gender policy and shared physical capacity.
- Failed allocation leaves counters and allocations unchanged.
- Reassignment is atomic and auditable.
- Late successful payment after hold expiry enters review and does not overbook.

### Payment
- Server creates Razorpay order for exact booking payable amount.
- Invalid checkout signature is rejected.
- Wrong order, amount or currency is rejected/flagged.
- Browser callback without verification does not confirm booking.
- Valid webhook is signature-verified and idempotent.
- Duplicate and out-of-order webhook deliveries do not duplicate transactions or inventory transitions.
- Reconciliation resolves stale pending states or creates a visible exception.
- Email outage does not reverse verified payment.

### Public lookup
- Exact registered mobile returns only approved fields.
- Unknown mobile returns generic no-result response.
- Lookup never exposes email, full mobile, age, gender, payment identifiers or admin notes.
- Rate limits and abuse monitoring are effective.
- Lookup remains available after registration closes.

### Admin
- Unauthenticated users cannot access admin APIs.
- Admin permissions are enforced server-side.
- Booking/participant changes require reason and audit record.
- Pricing can be configured before launch and is locked at go-live at service/API level.
- Manual room allocation and manual refund records are available.
- No public edit/cancel endpoint is exposed.
- Exports enforce permission and are audited.

## 4. Security acceptance criteria

- HTTPS enforced in production; database is not publicly accessible.
- Secrets are absent from source control, frontend bundles and logs.
- Admin password hashes use approved adaptive hashing.
- Session/token revocation works on logout and account disablement.
- CORS is restricted to approved origins.
- Common injection/XSS/CSRF protections are verified for the selected auth architecture.
- Public lookup rate limiting blocks automated enumeration attempts within configured thresholds.
- Audit logs capture sensitive admin actions without storing credentials/secrets.

## 5. Performance and resilience

Before launch, MGH must provide expected peak concurrent users/registration rate. Load tests must demonstrate acceptable response times under the agreed target. Inventory stress tests must prove no oversell under concurrent checkout. Test database restart, backend restart, email provider outage, delayed/duplicate webhooks, network interruption and backup restore. Exact numeric performance SLAs, RPO and RTO remain to be approved.

## 6. Browser/device and accessibility coverage

Test current supported Chrome, Safari/iOS, Android Chrome and desktop browsers selected by the project. Test narrow mobile screens, slow network and keyboard-only navigation. Verify visible focus, labelled controls, readable error messages, contrast and English/Tamil text wrapping. The final supported browser matrix should be documented before UAT.

## 7. UAT scenarios for organiser

1. Register one adult without accommodation.
2. Register multiple adults/children with different attendance dates.
3. Register Bed for one night and Floor Mat for both nights.
4. Validate participant-wise and booking-wise fee/subsidy totals.
5. Attempt registration with sold-out inventory.
6. Simulate simultaneous reservations for last available stock.
7. Complete Razorpay test payment and verify booking confirmation.
8. Simulate late payment after hold expiry and confirm review workflow.
9. Search booking by mobile and verify privacy-limited fields.
10. Admin assigns participants to rooms for each night.
11. Attempt invalid gender/capacity/type allocation and confirm rejection.
12. Admin records a manual refund and verifies financial report.
13. Generate attendance, church, accommodation and financial exports.
14. Verify English and Tamil public journey and email.

## 8. Release exit criteria

- All critical/high severity defects resolved or formally accepted with mitigation.
- All functional/security acceptance criteria passed.
- Payment sandbox, webhook and reconciliation tests passed.
- Inventory concurrency and expiry tests passed.
- Backup restore drill passed.
- UAT signed off by authorised MGH representative.
- Open critical policy decisions closed and reflected in documents/configuration.
- Production monitoring, support contacts and rollback plan ready.

## 9. Defect severity guidance

- **Critical:** payment integrity failure, data exposure, overbooking, unauthorised admin access, data loss; blocks release.
- **High:** core booking/registration/room allocation workflow unusable or incorrect; blocks release unless formally accepted with workaround.
- **Medium:** partial feature degradation with safe workaround.
- **Low:** cosmetic/content issue without material effect on correctness or accessibility.

## 10. Test data and evidence

Use synthetic participant/contact details and Razorpay test mode. Retain test run, environment/build version, test data reference, expected/actual result and defect ID. Never include live card data or production secrets in test evidence. Remove or anonymise test personal data according to retention policy.
