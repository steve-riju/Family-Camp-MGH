# Functional Requirements

## Family Camp Booking System

| Field | Value |
|---|---|
| Event | 15–17 January 2027 |
| Organiser | Madurai Gospel Hall (MGH) |
| Status | Requirements baseline for stakeholder review |
| Languages | English and Tamil |

## 1. Purpose and conventions

This document converts the BRD into testable system capabilities. “Must” denotes required V1 behaviour. “Should” denotes a recommended control. Items identified as pending approval must not be silently treated as confirmed policy. Backend validation is authoritative; frontend validation improves usability only.

## 2. Public website

### FR-PUB-01 — Camp information
The website must display the event name, 15–17 January 2027 dates, registration window, organiser, venue and contact details once supplied, registration state, language selector, fee information, accommodation information, privacy notice and applicable cancellation/refund policy.

### FR-PUB-02 — Language
The public journey must be available in English and Tamil. Language choice must persist through registration, review, payment result and email preference. All validation messages, status labels, system emails and receipt labels must have approved translations before launch.

### FR-PUB-03 — Registration availability
The backend must enforce the configured opening and closing timestamps in Asia/Kolkata. The default closing time is 15 January 2027 23:59 IST (submissions accepted until 23:59:59 IST); it is admin-configurable and must not be hardcoded. Hiding the Register button is not sufficient; the create-booking API must reject requests outside the registration window. Booking lookup remains available after registration closes.

### FR-PUB-04 — Booking contact
Collect a required primary mobile number and its confirmation entry. Normalise both before comparison and reject a mismatch. Explain that no OTP is sent and matching entries do not verify ownership. Email and additional mobile are optional and must be format-validated when supplied. Do not imply that an unverified number belongs to the submitter.

### FR-PUB-05 — Participants
A booking must contain one or more participants. Each participant requires name, age in completed years as entered by the user, gender, church name and place. Age must be a non-negative integer. The system classifies age 0–12 as Child and 13+ as Adult; it does not calculate age from date of birth. Gender choices remain pending organiser approval.

### FR-PUB-06 — Shared church/place entry
Provide a checkbox to copy a church name and place to all participants. Copy values to existing participants when enabled and to newly added participants while active. Preserve the ability to edit an individual participant. Warn before overwriting non-empty individual values. Final behaviour requires stakeholder confirmation as recorded in the open-questions register.

### FR-PUB-07 — Attendance
Allow each participant to select one or more actual attendance dates: 15, 16 and 17 January 2027. Store the dates individually. Registration fee does not vary with number of attendance days. Attendance selection must not automatically select accommodation.

### FR-PUB-08 — Accommodation request
Accommodation is optional per participant. If selected, require accommodation type (Bed or Floor Mat) and one or both nights (15 January night, 16 January night). A participant may select different nights independently of attendance dates. A participant without accommodation must not create an inventory reservation or consume accommodation capacity.

### FR-PUB-09 — Price quote
Before payment, show participant-level registration fee, accommodation gross charge by night, MGH subsidy by night, participant payable and booking total. The quote must be calculated by the backend using the active locked pricing version and live availability rules. Frontend-supplied totals must never be trusted.

### FR-PUB-10 — Review and consent
Show a complete review of contact, participants, attendance, accommodation and price breakdown before booking creation/payment. Require acknowledgement of the displayed terms, privacy notice and cancellation/refund policy. The exact policy text must be approved before launch. Store policy/version and timestamp of acknowledgement.

### FR-PUB-11 — Booking creation and checkout
Create a booking using an idempotency key. If accommodation is requested, atomically reserve the requested inventory for five minutes. If no accommodation is requested, do not create an inventory hold. Create a Razorpay order server-side for the full payable amount. Prevent duplicate bookings/orders caused by retries.

### FR-PUB-12 — Payment result
Show a pending state until backend verification/webhook or reconciliation confirms the payment. A browser success callback alone must not confirm a booking. On verified full payment, mark the booking confirmed and convert held inventory to paid-unallocated inventory. On verified failure, release applicable hold according to payment/order state. Late success after hold expiry must enter PAYMENT_REVIEW and must not overbook.

### FR-PUB-13 — Booking result and receipt
Show an opaque booking reference, participant summary, payment status and amount after the backend determines the state. If an email address exists, queue booking details and payment receipt in the selected language. Email failure must not reverse booking/payment state.

### FR-PUB-14 — Public booking lookup
Allow lookup by the registered primary mobile number alone, without OTP. Return only the approved fields: participant name, church, place, payment status and accommodation details. Do not return full mobile number, email, age, gender, payment IDs, transaction identifiers, admin notes or audit data. Apply rate limiting, generic no-result responses and abuse monitoring. This feature is a documented privacy risk because mobile possession is not verified.

## 3. Admin portal

### FR-ADM-01 — Admin access
Only authenticated and authorised admins may access admin routes and APIs. Admin login, logout, session expiry and credential recovery must be supported according to the security design. Roles are not final; V1 may use one admin role if approved.

### FR-ADM-02 — Dashboard
Display operational totals including bookings, participants, paid/pending/review bookings, attendance by date, accommodation demand by night/type, unallocated paid accommodation and available inventory. Define metric formulas consistently with the reports document.

### FR-ADM-03 — Booking search and detail
Search/filter bookings by reference, contact mobile (masked in lists), participant, church/place, booking/payment status and date. View booking contact, participant details, attendance, accommodation, price snapshots, payment history and audit-relevant changes according to permission.

### FR-ADM-04 — Participant maintenance
Admins may correct participant/contact details, attendance and accommodation selections. Require a reason, show financial/inventory impact and validate capacity. Post-payment changes must follow an approved additional-payment/refund/credit procedure; do not silently change paid amounts.

### FR-ADM-05 — Room hierarchy
Manage buildings, floors and rooms. Maintain room status, gender policy, physical capacity and per-night Bed/Floor Mat stock. Prevent deletion where historical reservations or allocations refer to a room; use inactive status instead.

### FR-ADM-06 — Manual room allocation
Show a queue of paid accommodation participants not yet assigned. Admins assign a participant to a room for each selected night. Validate gender policy, night, bed/mat stock and shared physical capacity in a transaction. No automatic room assignment is permitted. Record assigning admin, timestamp and reason where applicable.

### FR-ADM-07 — Inventory monitoring
Show aggregate inventory per night and accommodation type, active holds, paid-unallocated demand, allocated quantity and available quantity. Allow authorised capacity corrections only with audit trail and safeguards against reducing capacity below commitments. Whether capacity may be changed after launch requires approval.

### FR-ADM-08 — Pricing configuration
Allow authorised setup of registration rates, accommodation gross rates and MGH subsidies before public go-live. Validate all values and show a preview. Lock pricing atomically when the public site goes live. Enforce the lock in backend services/database policy, not merely by hiding UI controls. Preserve historical price snapshots.

### FR-ADM-09 — Payment operations
View Razorpay orders, payment attempts, webhook events, verification state and reconciliation exceptions. Never allow an admin to mark a payment successful without recorded evidence and a reasoned audited exception workflow. V1 manual refund records capture externally processed refunds; the app does not initiate gateway refunds under the current scope.

### FR-ADM-10 — Cancellation and refunds
Only admins can cancel bookings/participants. Require reason, policy basis, inventory impact and refund record where applicable. Eligibility and calculation rules remain pending approval. Manual refund execution is outside the app; record amount, date, method/reference and operator without storing sensitive banking credentials.

### FR-ADM-11 — Reports and exports
Provide authorised reports for registrations, participants, attendance, church/place, age group, accommodation demand/allocations, stay duration, payments, subsidies, refunds and financial summary. Exports must follow least privilege and avoid exposing unnecessary personal data.

### FR-ADM-12 — Audit trail
Record admin login/security events and sensitive actions: participant edits, booking changes, cancellations, pricing lock, inventory changes, room allocations, payment exceptions, refund records, exports and settings changes. Audit entries must be append-only for normal admin users.

## 4. Background and integration requirements

- Expire inventory holds after five minutes using server time; expiration must be safe under concurrent workers.
- Process Razorpay webhooks idempotently and verify signatures against the raw request body.
- Reconcile stale/pending payments against Razorpay using server-to-server verification.
- Use a durable email outbox with retries and failure status.
- Monitor payment-review exceptions, webhook failures, expired holds, email delivery failures and backup failures.

## 5. Cross-cutting requirements

- All money values are stored/transferred as integer paise.
- All event dates and registration cutoffs use Asia/Kolkata.
- Use HTTPS in production and secure admin session handling.
- Backend validates all user input, prices, status transitions and inventory operations.
- Use database transactions/locking for inventory and payment state changes.
- Maintain English/Tamil labels and content parity.
- Provide accessible labels, keyboard navigation, visible focus and mobile-friendly controls.
- Do not log secrets, full payment payloads or unnecessary personal data.

## 6. Explicitly unresolved requirements

Registration close time; gender options and mixed-family exception policy; room capacity unit and room stock confirmation; late-payment handling details; refund/cancellation policy; post-payment adjustment process; admin roles; booking-contact-as-participant rule; additional-mobile purpose; email triggers/language; accommodation sold-out registration policy; receipt versus invoice; retention; venue/contact data; hosting/email provider; final technology approval. Refer to `15-OPEN-QUESTIONS.md` for the decision register.
