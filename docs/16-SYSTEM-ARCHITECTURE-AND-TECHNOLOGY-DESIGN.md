# System Architecture and Technology Design

## Family Camp Booking System

| Field | Value |
|---|---|
| Document | 16-SYSTEM-ARCHITECTURE-AND-TECHNOLOGY-DESIGN.md |
| Version | 1.0 |
| Status | Recommended architecture proposal; stack requires stakeholder approval |
| Event | 15–17 January 2027 |
| Registration | 26 December 2026 – 15 January 2027 |
| Languages | English and Tamil |

## 1. Purpose

This document describes the proposed application architecture, technology choices, integrations, deployment topology, security boundaries and operational workflows for the Family Camp Booking System.

The architecture is intentionally a modest modular web application rather than a microservices system. The event is time-bound, the workflows are closely related, and inventory/payment consistency is easier to guarantee with one backend and one transactional relational database.

## 2. Architecture goals

1. Mobile-first public registration with no participant account and no OTP.
2. Secure, authenticated admin portal.
3. Multiple participants per booking with individual attendance and accommodation selections.
4. Server-authoritative pricing and booking snapshots.
5. Concurrency-safe five-minute inventory holds.
6. Manual room allocation with gender policy and shared room capacity validation.
7. Reliable Razorpay payment verification, webhook handling and reconciliation.
8. Optional bilingual email receipts and booking details.
9. English and Tamil public/admin interfaces.
10. Straightforward deployment, monitoring, backup and recovery before the January 2027 event.

## 3. Recommended high-level architecture

```mermaid
flowchart TB
    U[Participant mobile browser] --> CDN[HTTPS CDN / Web host]
    A[Admin desktop or mobile browser] --> CDN
    CDN --> FE[Angular public website and admin portal]
    FE -->|HTTPS JSON API| API[Spring Boot modular monolith]
    API --> DB[(MySQL 8 InnoDB)]
    API --> RZ[Razorpay Orders / Payments API]
    RZ -->|Signed webhook| API
    API --> MAIL[Email provider SMTP / API]
    API --> JOB[Scheduled jobs and outbox worker]
    JOB --> DB
    API --> OBS[Logs / metrics / alerts]
    JOB --> OBS
    ADMIN[Authorised admin] --> FE
```

### 3.1 Main components

- **Public frontend:** event information, registration, quote, checkout, confirmation and mobile-number booking lookup.
- **Admin frontend:** dashboard, bookings, participant management, inventory/rooms, manual allocations, payments, manual refunds and reports.
- **Backend API:** all business rules, validation, pricing, reservation, payment verification, room allocation and report aggregation.
- **MySQL database:** transactional source of truth.
- **Razorpay:** hosted checkout/payment collection and payment status provider.
- **Email provider:** optional booking detail and receipt delivery; no WhatsApp service.
- **Background worker/scheduler:** expire five-minute holds, process email outbox, reconcile stale payment orders and run scheduled operational tasks.
- **Monitoring:** application health, payment failures, webhook errors, inventory exceptions, email failures and backup status.

## 4. Recommended technology stack

The following is a recommended default, not a confirmed user instruction. Approve or replace it before scaffolding the project.

| Layer | Recommended technology | Reason |
|---|---|---|
| Frontend | Angular 18+ with TypeScript | Structured component architecture, forms, routing and admin/public areas |
| UI | Angular Material + SCSS | Accessible form controls, tables, dialogs and responsive layouts |
| Frontend structure | One Angular application with public and admin route areas | Shared design system and API client without duplicate deployments |
| Backend | Java 21 + Spring Boot 3.x | Mature REST, validation, security, scheduling and transaction support |
| Persistence | Spring Data JPA / Hibernate | Relational mapping and transaction integration |
| Database | MySQL 8.x, InnoDB | Foreign keys, row locks and transactional consistency |
| Migrations | Flyway | Version-controlled schema and seed changes |
| API documentation | OpenAPI 3 / springdoc | Contract visibility and frontend integration |
| Payment | Razorpay Checkout + Orders API + Webhooks | Selected gateway; backend owns order creation and verification |
| Email | SMTP or transactional email API | Optional booking/receipt emails with retry support |
| Hosting | Static frontend hosting + HTTPS backend hosting | Separates public assets from API runtime |
| Reverse proxy | Nginx or managed ingress | TLS termination, routing, request limits and security headers |
| Build/CI | Maven + npm + GitHub Actions or equivalent | Repeatable builds and controlled deployment |

Avoid microservices, message brokers and Kubernetes for V1 unless hosting constraints or load tests demonstrate a genuine need. A database-backed outbox and scheduled worker are sufficient for this event-scale workflow.

## 5. Frontend design

### 5.1 Application areas

Suggested routes:

```text
/
├── /en or /ta
├── /register
├── /booking/review
├── /booking/payment/:reference
├── /booking/confirmation/:reference
├── /booking/lookup
└── /admin
    ├── /login
    ├── /dashboard
    ├── /bookings
    ├── /participants
    ├── /inventory/buildings
    ├── /inventory/rooms
    ├── /accommodation/allocations
    ├── /payments
    ├── /refunds
    ├── /reports
    └── /settings
```

Protect every admin route with frontend route guards for usability, but enforce all authorization on the backend. Hiding a route or button is not security.

### 5.2 Mobile-first registration

- Design for narrow mobile screens first; desktop should be an enhanced layout, not a separate workflow.
- Use a multi-step flow with visible progress: contact → participants → attendance/accommodation → review → payment.
- Allow multiple participants to be added/removed before booking submission.
- Reuse church/place values with a checkbox, then permit per-participant overrides.
- Require the mobile number to be entered twice; show a clear message that this checks typing only and does not verify ownership.
- Keep email optional and explain that booking details/receipt are sent there if supplied.
- Show separate attendance-date and overnight-night selectors.
- Show participant-level pricing and group totals before payment.
- After booking creation, show the five-minute payment countdown and explain that the hold expires.
- Do not trust frontend totals or availability; render values returned by the backend.
- On payment return, call backend verification and display the server-confirmed status.

### 5.3 Admin interface

- Desktop-first responsive dashboard with usable tablet/mobile layouts.
- Search/filter/paginate bookings and participants.
- Accommodation queue grouped by night, type and allocation state.
- Room map/list showing building, floor, room, gender policy, bed stock, mat stock, shared capacity and occupants.
- Confirm destructive or financially material actions with reason capture.
- Show audit history and payment reconciliation status.
- Disable price editing after public launch both visually and server-side.

### 5.4 English and Tamil

- Use translation keys rather than duplicating components.
- Store the user's selected language on booking for email template selection.
- Store canonical values/codes in the database; translate labels in the frontend.
- Verify Tamil font rendering, line wrapping, validation messages, date formats and email templates on mobile devices.
- Do not translate identifiers, payment references or room codes.

## 6. Backend modular monolith

Recommended logical packages/modules:

```text
com.madurai.familycamp
├── config
├── common
│   ├── api
│   ├── exception
│   ├── security
│   └── audit
├── camp
├── booking
├── participant
├── attendance
├── pricing
├── inventory
│   ├── building
│   ├── floor
│   ├── room
│   ├── reservation
│   └── allocation
├── payment
│   ├── razorpay
│   ├── webhook
│   └── reconciliation
├── refund
├── notification
├── admin
└── reporting
```

Module boundaries should be enforced in code, but all modules can share one deployable Spring Boot application and one MySQL database.

### 6.1 Backend responsibilities

- Validate registration window and participant fields.
- Derive CHILD/ADULT from entered age (0–12 / 13+).
- Calculate all charges and subsidies from the published pricing version.
- Create immutable price snapshots.
- Atomically reserve aggregate inventory for five minutes.
- Create Razorpay order and verify payment server-side.
- Process signed webhooks idempotently.
- Reconcile local payment state with Razorpay when callbacks/webhooks are delayed or missing.
- Confirm booking only after verified successful payment.
- Flag late successful payment after hold expiry for admin review.
- Manage room hierarchy and manual room assignments.
- Validate room gender policy, bed/mat stock and shared physical capacity.
- Record manual cancellations and refunds.
- Queue optional email notifications and retry failures.
- Enforce admin permissions and audit actions.

### 6.2 Transaction and concurrency design

MySQL transactions and row-level locks are essential for inventory and payment state transitions. For every inventory hold/allocation:

- Lock affected inventory counters/room-night rows in deterministic order.
- Recheck available quantities inside the transaction.
- Update counters and insert reservation/allocation rows atomically.
- Use idempotency keys and unique constraints to prevent duplicate effects.
- Do not hold database locks while a user is interacting with Razorpay.

The five-minute reservation is a server-side inventory expiry and applies only when the booking requests accommodation. A booking without accommodation has no inventory hold. A scheduler cleans expired holds, but each new inventory request must also release expired holds synchronously before checking stock.

## 7. Pricing model

The following are initial values supplied by the organiser; the backend must load them from a published database pricing version rather than hardcoding them in application logic.

| Rule | Amount |
|---|---:|
| Adult registration | ₹200 per participant |
| Child registration | ₹100 per participant |
| Bed gross | ₹300 per night |
| Bed MGH subsidy | ₹150 per night |
| Floor Mat gross | ₹100 per night |
| Floor Mat MGH subsidy | ₹100 per night |

Formula:

```text
participant_registration = age_category_registration_fee
accommodation_gross = sum(selected_nights * selected_type_gross_rate)
accommodation_subsidy = sum(selected_nights * selected_type_subsidy)
participant_payable = participant_registration + accommodation_gross - accommodation_subsidy
booking_payable = sum(participant_payable for all participants)
```

Attendance days do not affect the registration fee or accommodation amount. Accommodation is charged for the selected overnight periods only. The backend stores all amounts in paise.

Prices must be configured and validated before public go-live, then published and locked. Existing bookings keep their price snapshots. If an emergency correction is required after launch, do not silently edit pricing; require an explicitly approved controlled migration/exception and preserve original booking snapshots.

## 8. Razorpay integration architecture

### 8.1 Order creation

1. Backend creates the booking and five-minute hold.
2. Backend calculates payable amount from database pricing snapshots.
3. Backend creates a Razorpay order using server-side credentials.
4. Backend stores provider order ID and expected amount/currency.
5. Frontend opens Razorpay Checkout using the public Key ID and returned order ID.

### 8.2 Payment verification

- Frontend sends checkout callback identifiers/signature to backend.
- Backend verifies the signature using the secret stored only server-side.
- Backend checks payment/order status and amount/currency.
- Webhook is independently signature-verified and processed idempotently.
- Booking becomes confirmed only after trusted verification/capture.
- If payment succeeds after hold expiry, route to `PAYMENT_REVIEW`; never oversell silently.

### 8.3 Webhook reliability

- Verify the exact raw request body using the configured Razorpay webhook secret and signature header.
- Persist event receipt/idempotency marker.
- Acknowledge quickly after safe persistence; process business updates transactionally.
- Handle duplicate, delayed and out-of-order events.
- Reconcile stale `PENDING` payments using Razorpay APIs and admin review.
- Alert on signature failures, amount mismatches and unresolved paid bookings.

### 8.4 Refund handling

Current business requirement is manual refunds by admin. The application records refund amount, method, external reference, status, reason and operator. It does not need to call Razorpay's refund API unless the organiser later approves automated refunds.

## 9. Email architecture

Email is optional. If the booking contact supplies an email address, send booking details and the payment receipt after payment is verified. No WhatsApp integration is included.

Recommended implementation:

- Use an email provider SMTP/API with credentials in secret configuration.
- Persist notification jobs in an outbox table in the same transaction as booking confirmation.
- A worker sends the email after commit and retries transient failures with bounded backoff.
- Email failure must never reverse payment or booking confirmation.
- Store template language (`en`/`ta`) from the booking.
- Do not include unnecessary sensitive details in email.
- Record delivery state (`PENDING`, `SENT`, `FAILED`) and provider message ID if available.

V14 adds the standalone gift offering receipt (`GIFT_OFFERING_RECEIPT`, English).
- **When:** queued in the same transaction that marks the offering paid, and only if an email was given.
- **Duplicates:** the dedupe key `GIFT_OFFERING_RECEIPT:gift:{id}` means webhook redelivery or a repeated verify never sends a second copy.
- **Subject:** "Thank You for Your Gift Offering – Family Camp 2027".
- **Greeting:** "Dear {name}," or "Dear friend," when no name was given.
- **Content:** receipt number, payment date, Razorpay reference, status *Successful*, amount, 2 Corinthians 9:7 (NIV).
- **Signature:** "Family Camp Organising Team / Madurai Gospel Hall".
- **Rendering:** at send time from persisted data, and only while the offering is paid.

Still confirm whether admin edits, cancellation and refund events should also trigger emails.

## 10. Deployment topology

Recommended production topology:

```mermaid
flowchart TB
    B[Mobile / Desktop Browser] --> DNS[DNS + HTTPS]
    DNS --> STATIC[Static Frontend Hosting]
    DNS --> PROXY[API Reverse Proxy / HTTPS]
    STATIC --> API[Spring Boot API]
    PROXY --> API
    API --> DB[(Private MySQL 8)]
    API --> RZ[Razorpay HTTPS API]
    RZ -->|HTTPS webhook| PROXY
    API --> EMAIL[SMTP / Email API]
    API --> BACKUP[Encrypted database backups]
    API --> LOGS[Central logs and monitoring]
```

Deployment requirements:

- Serve frontend and API over HTTPS only.
- Keep MySQL on a private network; never expose database port publicly.
- Use environment-specific configuration for database, Razorpay, email and admin secrets.
- Keep Razorpay Key Secret and webhook secret out of Git and frontend bundles.
- Configure firewall rules to expose only required HTTP/HTTPS ports.
- Use a reverse proxy with request-size limits, TLS configuration, security headers and rate limiting.
- Separate development, staging/test and production environments.
- Use Flyway migrations; take a backup before production schema changes.
- Deploy immutable build artifacts; maintain a rollback procedure.
- Configure database backups and test restoration, not merely backup creation.
- Monitor API health, database connections, disk space, webhook failures, payment reconciliation backlog and email queue.

A single modest VPS or managed application host plus managed/private MySQL may be sufficient, but final hosting choice depends on budget, availability and who will operate it. Do not assume a developer laptop or office desktop is an acceptable production host without power, network, security, backup and uptime controls.

## 11. Environments and configuration

Required environment configuration (names illustrative):

```properties
APP_ENV=production
APP_BASE_URL=https://<public-host>
API_BASE_URL=https://<api-host>
DB_URL=jdbc:mysql://<private-db-host>:3306/family_camp
DB_USERNAME=<secret>
DB_PASSWORD=<secret>
RAZORPAY_KEY_ID=<public-key-id>
RAZORPAY_KEY_SECRET=<server-secret>
RAZORPAY_WEBHOOK_SECRET=<webhook-secret>
EMAIL_HOST=<smtp-host>
EMAIL_PORT=<port>
EMAIL_USERNAME=<secret>
EMAIL_PASSWORD=<secret>
EMAIL_FROM=<verified-sender>
REGISTRATION_OPEN_AT=2026-12-26T00:00:00+05:30
REGISTRATION_CLOSE_AT=<approved-IST-timestamp>
INVENTORY_HOLD_MINUTES=5
```

Do not commit real values. Keep secrets in the hosting platform's secret manager or protected environment variables. Rotate credentials if exposed.

## 12. Security design

- HTTPS everywhere; TLS certificates renewed automatically.
- Admin password hashing with Argon2id or BCrypt and secure session/token handling.
- Login throttling, session revocation and least-privilege admin roles.
- Backend authorization for every admin endpoint.
- Public mobile lookup is intentionally unauthenticated and exposes the approved participant/church/place/payment/accommodation fields. This is a known privacy risk, not secure identity verification.
- Apply strict rate limits by IP and normalized mobile, generic lookup errors and monitoring for enumeration patterns.
- Do not return full contact number, email, age, gender, gateway IDs or internal notes in public lookup.
- Validate and encode all user input; use parameterized queries/JPA; protect against XSS, SQL injection and mass assignment.
- Validate Razorpay checkout signature and webhook signature server-side.
- Keep payment and email secrets server-side.
- Use CSRF protection when cookie-based admin sessions are used.
- Restrict CORS to the deployed frontend origin(s).
- Audit all sensitive admin actions and exports.
- Encrypt backups and restrict access to production database dumps.
- Define privacy notice, retention period and deletion/anonymisation process before launch.

## 13. Reliability, monitoring and recovery

Minimum operational monitoring:

- API uptime and health endpoint.
- Database connectivity, connection pool saturation and storage.
- Booking creation errors and inventory-unavailable responses.
- Active/expired hold counts and stuck holds.
- Razorpay order creation failures, signature failures, webhook backlog and payment reconciliation mismatches.
- Paid bookings in `PAYMENT_REVIEW`.
- Email outbox backlog and delivery failures.
- Room allocation capacity violations (must remain zero).
- Backup completion and restore test status.

Recovery requirements:

- Automated encrypted database backups at a frequency appropriate to registration/payment volume.
- Point-in-time recovery if supported by the chosen database service.
- Documented restore procedure and named operator.
- Daily reconciliation of local successful payments against Razorpay during registration and camp operations.
- Manual incident checklist for gateway outage, API outage, email outage and database restore.

## 14. Testing strategy

- Unit tests for age category, pricing, subsidy, attendance/night independence and registration-window rules.
- Integration tests for booking + hold transaction, hold expiry and release, Razorpay verification/webhook idempotency, late payment and manual refund recording.
- Concurrency tests for simultaneous requests competing for the final bed/mat capacity.
- Room allocation tests for shared capacity across beds/mats, per-night capacity and gender policy.
- Frontend tests for mobile forms, bilingual labels, validation, countdown, payment return and lookup.
- End-to-end tests using Razorpay test mode and webhook simulation.
- Security tests for public lookup enumeration, admin authorization, rate limiting, secret leakage and input validation.
- Backup/restore rehearsal before public launch.

## 15. Delivery sequence

1. Approve BRD, unresolved policies and this architecture proposal.
2. Confirm hosting, email provider and final admin roles.
3. Create database schema and Flyway migrations.
4. Implement pricing and booking validation.
5. Implement inventory pool, five-minute holds and concurrency controls.
6. Implement Razorpay order creation, verification, webhooks and reconciliation.
7. Implement public mobile-first bilingual registration and lookup.
8. Implement admin booking, inventory and room allocation workflows.
9. Implement manual cancellation/refund recording and reports.
10. Complete security, payment, load, mobile and recovery testing.
11. Freeze pricing, publish registration, monitor daily and reconcile payments.

## 16. Decisions requiring approval

- Approve Angular + Spring Boot + Java 21 + MySQL 8 as the stack, or specify alternatives.
- Select production hosting and database hosting.
- Select and verify the sender/domain for email delivery.
- Approve admin roles and access boundaries.
- Confirm final gender codes and mixed-gender family room exceptions.
- Confirm whether bed and mat each consume exactly one physical room-capacity unit.
- ~~Confirm exact registration closing time on 15 January 2027 (IST).~~ Confirmed 22 Dec 2026: 23:59 IST default, admin-configurable.
- Approve late successful payment after hold expiry procedure.
- Approve cancellation/refund policy and admin post-payment modification handling.
- Approve public lookup privacy notice and rate-limit policy.
- Approve data retention and backup retention periods.
