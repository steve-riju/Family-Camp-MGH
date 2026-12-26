# Database Design and ER Diagram

## Family Camp Booking System

| Field | Value |
|---|---|
| Document | 09-DATABASE-DESIGN.md |
| Version | 1.0 |
| Status | Technical design proposal for review |
| Event | 15–17 January 2027 |
| Currency | INR |
| Time zone | Asia/Kolkata (IST) |

## 1. Purpose

This document proposes a relational database design for the Family Camp Booking System. It covers booking contacts, multiple participants, attendance dates, pricing snapshots, room hierarchy, shared room capacity, five-minute inventory holds, manual accommodation allocations, Razorpay transactions, and manually processed refunds.

The database is designed around these invariants:

1. A booking may contain one or many participants.
2. Each participant independently selects attendance dates and may independently request accommodation.
3. Attendance dates and overnight accommodation dates are separate concepts.
4. The only accommodation nights are 15 January 2027 and 16 January 2027.
5. Bed and floor-mat occupants both consume one shared physical room-capacity slot per night.
6. Accommodation inventory is reserved before payment for five minutes; it is not assigned to a room until an admin performs manual allocation.
7. A verified payment must not be lost because a browser closes or an email fails.
8. Amounts and pricing inputs used for an existing booking are immutable snapshots; published prices are locked after public launch.
9. A payment can have multiple gateway events/attempts, and webhook delivery can be repeated.
10. Admin changes, room assignments, cancellations and refund records are auditable.

## 2. Recommended database engine and conventions

Recommended default: MySQL 8.0 or later, InnoDB, `utf8mb4`, UTC timestamps stored consistently, and `Asia/Kolkata` used for camp-facing dates and registration-window checks. The event dates should be stored as SQL `DATE` values, not as UTC timestamps.

- Primary keys: `BIGINT` auto-increment or UUID. For a single-camp system, `BIGINT` is operationally simple; expose opaque public booking references separately.
- Money: store integer paise (`BIGINT`), never floating-point values. ₹200 = 20000 paise.
- Quantities: integer values; no fractional occupants.
- Use foreign keys, unique constraints and check constraints where supported by the deployed MySQL version.
- Use optimistic locking (`version`) for records updated by concurrent admin actions.
- Use soft-delete/status fields for business records; do not hard-delete paid bookings or financial records.
- Store phone numbers as strings, preserving country code; normalize to E.164 where practical. Do not store them as numeric columns.
- Store the raw Razorpay webhook body and signature verification result only as needed for audit/replay, with access restricted and retention defined.

## 3. Entity relationship diagram

The diagram is a logical model. Exact column types, indexes and migration naming can be finalized during implementation.

```mermaid
erDiagram
    BOOKING ||--|{ PARTICIPANT : contains
    BOOKING ||--o{ PAYMENT_ORDER : has
    BOOKING ||--o{ ACCOMMODATION_RESERVATION : holds
    BOOKING ||--o{ REFUND : may_have
    BOOKING ||--o{ AUDIT_LOG : audited_by
    PARTICIPANT ||--o{ PARTICIPANT_ATTENDANCE : attends
    CAMP_DATE ||--o{ PARTICIPANT_ATTENDANCE : selected_for
    PARTICIPANT ||--o{ PARTICIPANT_ACCOMMODATION : requests
    CAMP_NIGHT ||--o{ PARTICIPANT_ACCOMMODATION : selected_for
    ACCOMMODATION_RESERVATION ||--|{ RESERVATION_ITEM : contains
    CAMP_NIGHT ||--o{ INVENTORY_POOL : tracks
    ACCOMMODATION_TYPE ||--o{ INVENTORY_POOL : tracks
    PARTICIPANT ||--o{ RESERVATION_ITEM : held_for
    CAMP_NIGHT ||--o{ RESERVATION_ITEM : held_on
    BUILDING ||--o{ FLOOR : contains
    FLOOR ||--o{ ROOM : contains
    ROOM ||--o{ ROOM_NIGHT_CAPACITY : configured_for
    CAMP_NIGHT ||--o{ ROOM_NIGHT_CAPACITY : applies_to
    CAMP_NIGHT ||--o{ ROOM_NIGHT_CAPACITY : applies_to
    ROOM_NIGHT_CAPACITY ||--o{ ROOM_ALLOCATION : allocates
    PARTICIPANT ||--o{ ROOM_ALLOCATION : assigned_to
    CAMP_NIGHT ||--o{ ROOM_ALLOCATION : allocated_on
    ACCOMMODATION_TYPE ||--o{ ROOM_NIGHT_CAPACITY : limits
    ACCOMMODATION_TYPE ||--o{ PARTICIPANT_ACCOMMODATION : chosen_as
    ACCOMMODATION_TYPE ||--o{ RESERVATION_ITEM : held_as
    PAYMENT_ORDER ||--o{ PAYMENT_TRANSACTION : receives
    PAYMENT_TRANSACTION ||--o{ PAYMENT_WEBHOOK_EVENT : reported_by
    PAYMENT_TRANSACTION ||--o{ REFUND : refunded_by
    PRICING_VERSION ||--o{ BOOKING : priced_under
    PRICING_VERSION ||--o{ PRICE_RULE : contains
    ADMIN_USER ||--o{ ROOM_ALLOCATION : assigns
    ADMIN_USER ||--o{ AUDIT_LOG : performs

    BOOKING {
      bigint id PK
      varchar public_reference UK
      varchar primary_mobile
      varchar email nullable
      varchar preferred_language
      varchar booking_status
      bigint pricing_version_id FK
      bigint gross_total_paise
      bigint subsidy_total_paise
      bigint payable_total_paise
      datetime created_at
      datetime confirmed_at nullable
      int version
    }
    PARTICIPANT {
      bigint id PK
      bigint booking_id FK
      varchar full_name
      int entered_age
      varchar age_category_snapshot
      varchar gender_code
      varchar church_name
      varchar place
      boolean needs_accommodation
      varchar accommodation_preference nullable
      varchar participant_mobile nullable
      varchar status
    }
    PARTICIPANT_ATTENDANCE {
      bigint participant_id PK,FK
      date camp_date PK,FK
    }
    CAMP_DATE {
      date camp_date PK
      boolean registration_selectable
    }
    CAMP_NIGHT {
      date night_date PK
      boolean accommodation_selectable
    }
    PARTICIPANT_ACCOMMODATION {
      bigint id PK
      bigint participant_id FK
      date night_date FK
      varchar accommodation_type_code FK
    }
    ACCOMMODATION_TYPE {
      varchar code PK
      varchar display_name
      boolean active
    }
    BUILDING {
      bigint id PK
      varchar name
      varchar notes
      boolean active
    }
    FLOOR {
      bigint id PK
      bigint building_id FK
      varchar name
      boolean active
    }
    ROOM {
      bigint id PK
      bigint floor_id FK
      varchar room_number
      varchar gender_policy
      int physical_capacity
      boolean active
    }
    INVENTORY_POOL {
      bigint id PK
      date night_date FK
      varchar accommodation_type_code FK
      int total_quantity
      int held_quantity
      int paid_unallocated_quantity
      int allocated_quantity
      int version
    }
    ROOM_NIGHT_CAPACITY {
      bigint id PK
      bigint room_id FK
      date night_date FK
      varchar accommodation_type_code FK
      int type_capacity
      int allocated_quantity
      int version
    }
    ACCOMMODATION_RESERVATION {
      bigint id PK
      bigint booking_id FK
      varchar reservation_status
      datetime created_at
      datetime expires_at
      datetime converted_at nullable
    }
    RESERVATION_ITEM {
      bigint id PK
      bigint reservation_id FK
      bigint participant_id FK
      date night_date FK
      varchar accommodation_type_code FK
      int quantity
    }
    ROOM_ALLOCATION {
      bigint id PK
      bigint participant_id FK
      bigint room_night_capacity_id FK
      date night_date FK
      varchar accommodation_type_code FK
      varchar allocation_status
      bigint assigned_by_admin_id FK
      datetime assigned_at
    }
    PRICING_VERSION {
      bigint id PK
      varchar version_name
      varchar status
      datetime published_at nullable
      datetime locked_at nullable
    }
    PRICE_RULE {
      bigint id PK
      bigint pricing_version_id FK
      varchar participant_category
      varchar accommodation_type_code nullable
      bigint registration_fee_paise
      bigint price_per_night_paise
      bigint subsidy_per_night_paise
    }
    PAYMENT_ORDER {
      bigint id PK
      bigint booking_id FK
      varchar provider
      varchar provider_order_id UK
      bigint amount_paise
      varchar currency
      varchar order_status
      datetime created_at
    }
    PAYMENT_TRANSACTION {
      bigint id PK
      bigint payment_order_id FK
      varchar provider_payment_id UK
      varchar payment_status
      bigint amount_paise
      varchar method nullable
      datetime captured_at nullable
    }
    PAYMENT_WEBHOOK_EVENT {
      bigint id PK
      varchar provider_event_id nullable
      varchar event_type
      varchar payload_hash
      boolean signature_valid
      varchar processing_status
      datetime received_at
    }
    REFUND {
      bigint id PK
      bigint booking_id FK
      bigint payment_transaction_id FK
      bigint amount_paise
      varchar refund_method
      varchar external_reference nullable
      varchar refund_status
      text admin_reason
      bigint recorded_by_admin_id FK
      datetime processed_at nullable
    }
    ADMIN_USER {
      bigint id PK
      varchar username UK
      varchar password_hash
      varchar status
      datetime last_login_at nullable
    }
    AUDIT_LOG {
      bigint id PK
      bigint admin_user_id FK
      varchar entity_type
      bigint entity_id
      varchar action
      text reason
      json before_snapshot
      json after_snapshot
      datetime created_at
    }
```

## 4. Tables and relationships

### 4.1 Booking and participant tables

#### `booking`

One row represents one registration checkout/group. The primary mobile number belongs to the booking contact and is the public lookup key. A booking may have multiple participants. Multiple bookings may share the same mobile number.

Suggested columns:

| Column | Type | Rules |
|---|---|---|
| `id` | BIGINT | Primary key |
| `public_reference` | VARCHAR(24) | Unique, random, non-sequential reference shown to user |
| `primary_mobile` | VARCHAR(20) | Required; normalized string |
| `email` | VARCHAR(254) | Nullable |
| `preferred_language` | VARCHAR(5) | `en` or `ta` |
| `booking_status` | VARCHAR(32) | `PENDING_PAYMENT`, `CONFIRMED`, `CANCELLED`, `EXPIRED`, `PAYMENT_REVIEW` |
| `pricing_version_id` | BIGINT | Required FK |
| `gross_total_paise` | BIGINT | Registration + gross accommodation |
| `subsidy_total_paise` | BIGINT | MGH subsidy |
| `payable_total_paise` | BIGINT | Gross minus subsidy |
| `created_at`, `updated_at` | DATETIME(3) | Audit timestamps |
| `confirmed_at` | DATETIME(3) | Nullable |
| `version` | INT | Optimistic locking |

**V13 (`V13__subsidy_waiver_and_gift.sql`, approved 26 Dec 2026).** These columns are added to `booking` and `booking_price_snapshot`:
- `subsidy_opt_out` TINYINT(1)
- `accommodation_subsidy_waived_paise`
- `gift_paise`

All three are NOT NULL DEFAULT 0, so existing rows are unchanged. `participant_charge.accommodation_subsidy_waived_paise` and `charge_line.subsidy_waived_paise` are also added. CHECK constraints:
- payable = registration + gross − subsidy + gift.
- 0 ≤ waived ≤ gross.
- Waived only when opted out; subsidy 0 when opted out.
- gift ≥ 0.
- No waiver on REGISTRATION lines.

Full detail: docs/17.

**V14 (`V14__standalone_gift_offering.sql`, approved 26 Dec 2026).** These are the standalone gift offerings, independent of bookings (no `booking_id`). The migration is additive: three new tables, one nullable `email_outbox` column and a wider template CHECK.
- `gift_offering`: the offering.
  - Columns: unique `receipt_number` (`GIFT27-XXXXXX`), unique `access_token` (receipt secret), optional contributor name/mobile/email, `amount_paise` ≥ 100, status, unique `provider_order_id` / `provider_payment_id`, `verified_via`, `paid_at`, `refunded_paise` / `refund_status`, unique `idempotency_key` + `request_hash`, timestamps, `version`.
  - CHECKs tie status to the order, payment and refund columns.
- `gift_offering_payment`: one row per Razorpay payment id (unique). It holds the status, amount, method, how it was first verified, error details and `application_result` (APPLIED / DUPLICATE_PAYMENT / AMOUNT_MISMATCH). Rows are kept as history.
- `gift_offering_refund`: recorded refunds (amount > 0, method, reference, mandatory reason, admin). Rows are only ever added.
- `email_outbox.gift_offering_id` (FK) and template `GIFT_OFFERING_RECEIPT`. A CHECK makes that template require a gift offering and no booking.

Full SQL: docs/17 "V14".

Do not add a unique constraint to `primary_mobile`: one contact may create multiple bookings. Index it for lookup, and rate-limit lookup attempts at the API layer.

#### `participant`

One row per candidate. Required fields are name, entered age, gender, church name and place. `age_category_snapshot` is computed by the backend from entered age: 0–12 = CHILD; 13+ = ADULT. Store both entered age and the resulting category so historic calculations remain explainable.

The booking contact is not automatically a participant. If the contact is attending, they must be added as a participant and charged accordingly.

#### `participant_attendance`

Join table with composite primary key `(participant_id, camp_date)`. Only dates 2027-01-15, 2027-01-16 and 2027-01-17 are valid. At least one attendance date is required per participant.

#### `camp_night`

Seed exactly two accommodation nights: 2027-01-15 and 2027-01-16. This is intentionally separate from `camp_date` so attendance and accommodation remain independent.

#### `participant_accommodation`

One row for each participant/night/type selection. A participant with accommodation must have one row per selected night. A participant cannot select two accommodation types for the same night. Use a unique constraint on `(participant_id, night_date)`.

### 4.2 Pricing tables

#### `pricing_version` and `price_rule`

Create a draft pricing version, populate the rules, validate them, then publish and lock it immediately before the public website opens. Once locked, the application must reject price-rule edits through both UI and API. Do not rely on hiding the edit button.

Default seed values from the approved business proposal:

| Rule | Registration fee | Gross price/night | MGH subsidy/night | Participant accommodation/night |
|---|---:|---:|---:|---:|
| Adult registration | ₹200 | — | — | — |
| Child registration | ₹100 | — | — | — |
| Bed | — | ₹300 | ₹150 | ₹150 |
| Floor Mat | — | ₹100 | ₹100 | ₹0 |

Registration fee is charged once per participant regardless of attendance dates or number of nights. Accommodation is charged per selected night. The current proposal uses the same bed/mat rates and subsidies for adults and children.

Store a participant-level price breakdown as an immutable booking snapshot (either dedicated `booking_participant_charge` and `booking_charge_line` tables, or immutable JSON plus normalized line items). Recommended normalized structure:

- `booking_participant_charge`: participant, age category, registration fee, gross accommodation, subsidy and net payable.
- `booking_charge_line`: participant charge, charge type, night date nullable, accommodation type nullable, gross amount, subsidy amount, net amount, description snapshot.

The booking totals must equal the sum of participant charges. Never recompute an existing booking using the current active price table.

### 4.3 Inventory and room hierarchy

- `building` → `floor` → `room` represents the physical hierarchy.
- `inventory_pool` is the aggregate reservation counter for each night and accommodation type. It tracks `total_quantity`, `held_quantity`, `paid_unallocated_quantity` and `allocated_quantity`; available quantity is `total - held - paid_unallocated - allocated`. It is the concurrency-safe pool checked during public checkout, before a specific room is assigned.
- `room_night_capacity` defines the per-room stock for each night/type and tracks room-level allocations. The sum of room type capacities for a night/type must equal the configured aggregate pool total (or be reconciled by an admin-only inventory operation).
- `room.physical_capacity` is the maximum number of occupants for that room for a night.
- `room.gender_policy` is an admin-configured designation. Suggested values are configurable codes such as `MALE`, `FEMALE`, `FAMILY`, `MIXED`, `UNASSIGNED`; the organiser must approve the final options and exceptions.
- `room_night_capacity` defines each room's stock/capacity for each night and accommodation type (BED or MAT).
- The sum of bed and mat capacity for a room/night must not exceed `room.physical_capacity`.
- A bed or mat allocation consumes one occupant slot. If the organiser later decides the physical footprint differs, replace the one-slot rule with a configurable capacity-unit model before launch.

`room_night_capacity` should track type-specific stock and allocations. Shared room capacity is validated across all types for a given room/night. The backend must lock the relevant room/night capacity rows during allocation to prevent two admins allocating the final slot simultaneously.

### 4.4 Five-minute reservations

Use `accommodation_reservation` as a checkout hold header and `reservation_item` as its participant/night/type details. `expires_at = created_at + 5 minutes` in server time.

Recommended reservation statuses:

- `ACTIVE` — capacity held, not yet paid.
- `CONVERTED` — payment verified and quantities committed as paid but not yet room-assigned.
- `EXPIRED` — hold expired and inventory released.
- `RELEASED` — explicitly released because checkout/payment was abandoned or booking was cancelled.
- `PAYMENT_REVIEW` — payment succeeded after the hold expired or inventory could not be committed safely.

The system must prevent duplicate active holds for the same booking. Expiration must be enforced both by a scheduled cleanup job and synchronously during new inventory checks. Do not depend only on a background scheduler. A booking with no accommodation has no inventory hold; the five-minute inventory timer does not apply to it. The payment-order expiry/late-payment policy for a no-accommodation booking must follow the configured gateway/order behaviour and should not be inferred from the inventory hold rule.

A key distinction: a five-minute hold is temporary inventory protection, not a room allocation. The admin later assigns a paid participant to a specific room/night. When payment is verified while the hold is active, move the quantity from `held_quantity` to `paid_unallocated_quantity`; when admin allocates a room, move it from `paid_unallocated_quantity` to `allocated_quantity` and increment the matching room-night allocation count. Every transition must be transactional and idempotent.

### 4.5 Payment tables

Use separate payment order, transaction and webhook-event records:

- `payment_order`: local booking-to-Razorpay order mapping, expected amount and currency.
- `payment_transaction`: one or more gateway payment attempts/IDs, captured/failed state, method and timestamps.
- `payment_webhook_event`: idempotency and audit of webhook events. Persist event ID when supplied; otherwise use a stable payload/event hash plus provider identifiers.

A booking is confirmed only after backend verification of a successful/captured payment matching the expected amount, currency and Razorpay order. Browser callback data alone is not proof of payment.

### 4.6 Refund table

Refunds are manually processed by admin, potentially outside the application (for example through the Razorpay Dashboard or another approved payment channel). The system records:

- Booking and original payment transaction.
- Amount in paise.
- Refund method/channel.
- External refund/reference number, if any.
- Status: `PENDING`, `PROCESSED`, `FAILED`, `CANCELLED`.
- Admin reason, operator and timestamps.

Allow multiple partial refund records, but validate that cumulative processed refunds do not exceed the captured amount. Refund eligibility is governed by the organiser's policy, which is still to be approved.

### 4.7 Admin and audit tables

`admin_user` stores administrator identities and password hashes. Do not store plaintext passwords. Role/permission design can be a single `ADMIN` role for V1 unless stakeholders approve separate booking, accommodation and finance roles.

`audit_log` records before/after values and reasons for sensitive changes. At minimum audit booking edits, cancellation, room assignment/reassignment, inventory changes, pricing publication/lock, manual payment/refund records and admin account changes.

## 5. Key constraints and indexes

Recommended constraints:

- `UNIQUE(booking.public_reference)`.
- `INDEX(booking.primary_mobile, booking.created_at)`.
- `UNIQUE(participant_id, camp_date)` on attendance.
- `UNIQUE(participant_id, night_date)` on participant accommodation.
- `UNIQUE(building_id, floor.name)` or an equivalent floor naming rule.
- `UNIQUE(floor_id, room.room_number)`.
- `UNIQUE(room_id, night_date, accommodation_type_code)` on room-night capacity.
- `UNIQUE(night_date, accommodation_type_code)` on aggregate inventory pool.
- `UNIQUE(provider_order_id)` and `UNIQUE(provider_payment_id)`.
- Unique provider webhook event ID where the provider supplies a stable ID.
- Check nonnegative amounts, age >= 0, capacities >= 0, and refund totals <= captured payment.

Indexes:

- `booking.primary_mobile`, `booking.booking_status`, `booking.created_at`.
- `participant.booking_id`, `participant.full_name`, `participant.church_name`.
- `participant_attendance.camp_date`.
- `participant_accommodation.night_date`.
- `accommodation_reservation.reservation_status, expires_at`.
- `room_allocation.night_date, allocation_status, room_night_capacity_id`.
- `payment_order.booking_id`, `payment_transaction.provider_payment_id`, `payment_transaction.payment_status`.
- `refund.booking_id`, `refund.refund_status`.

## 6. Transaction boundaries and concurrency

### 6.1 Create booking and reserve inventory

Within one database transaction:

1. Validate registration window, participant data, selected dates and accommodation nights.
2. Calculate all amounts from the locked pricing version on the server.
3. Lock `inventory_pool` rows for each requested night/type in a deterministic order.
4. Expire stale holds that affect the same inventory counters.
5. Confirm `total - held - paid_unallocated - allocated` is sufficient for every requested type/night.
6. Insert booking, participants, attendance, accommodation selections, immutable price snapshots, reservation header/items.
7. Increment `held_quantity` and commit.
8. Create the Razorpay order using the persisted payable total. If gateway order creation fails, release the hold and mark the booking/order attempt appropriately.

Do not hold a database transaction open while the customer interacts with Razorpay.

### 6.2 Payment success

Within a database transaction after trusted server verification/webhook processing:

1. Lock the local payment order and booking.
2. Check idempotency: if the payment has already been applied, return success without repeating side effects.
3. Verify gateway order ID, payment ID, amount and currency.
4. If the reservation is still active, convert `held_quantity` to `paid_unallocated_quantity` and confirm the booking.
5. If the reservation expired, mark the booking/payment for admin review; do not silently oversell inventory or discard the verified payment.
6. Commit payment and booking state.
7. Trigger email through an outbox/retry mechanism after commit.

### 6.3 Manual room allocation

Within one transaction, lock the target room/night/type row and validate:

- Participant has paid/confirmed accommodation for that night and selected type.
- Participant is not already allocated to another room for that night.
- Room is active and configured for that night/type.
- Gender policy permits the allocation, or an authorised documented exception is recorded.
- Type-specific stock remains available.
- Total occupants across bed and mat allocations do not exceed physical capacity.

Then insert allocation, update counters and write audit log atomically.

## 7. Data lifecycle and retention

- Keep financial and booking records for the retention period approved by the organiser and applicable law/accounting requirements.
- Restrict access to phone numbers, email addresses, payment IDs and webhook payloads.
- Define backup retention and deletion/anonymisation policy before launch.
- Never delete captured payment/refund/audit history as a side effect of cancelling a booking.

## 8. Decisions still required

See `03-OPEN-QUESTIONS.md`. The database can be implemented with configurable fields for gender policy, admin roles and refund status, but production policy must be approved for mixed-gender family rooms, equal capacity units, late payment after hold expiry, refund eligibility and data retention.

## 9. Acceptance checks

- A booking with multiple participants persists all participant-specific dates and accommodation selections correctly.
- A participant may attend without accommodation.
- A participant may select one or both accommodation nights independently of attendance dates.
- Two concurrent checkouts cannot reserve the same final inventory unit.
- A hold expires after five minutes and releases inventory exactly once.
- A repeated Razorpay webhook does not duplicate payment confirmation, email or inventory conversion.
- A late successful payment is recorded and flagged for admin review if the hold has expired.
- Room allocations enforce gender policy, type stock and shared physical capacity.
- Price changes are impossible after the pricing version is locked; existing booking snapshots never change.
- Manual refunds are recorded and cumulative processed refunds cannot exceed captured amount.
