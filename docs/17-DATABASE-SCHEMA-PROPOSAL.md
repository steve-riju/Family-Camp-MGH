# Database Schema Proposal (Flyway V1)

## Family Camp Booking System

| Field | Value |
|---|---|
| Document | 17-DATABASE-SCHEMA-PROPOSAL.md |
| Version | 0.3 — **approved 22 Dec 2026** (incl. B1–B4 and the A3 clarification); implemented as Flyway V1–V11 + `R__reporting_views` |
| Date | 21 December 2026 |
| Target | MySQL 8.0.39, InnoDB, utf8mb4 / utf8mb4_0900_ai_ci |
| Supersedes | The logical model in `09-DATABASE-DESIGN.md` where this document differs (see §11) |
| Inputs | Docs 01–16 and the approved decisions D1–D14 and the gender/accommodation model (21 Dec 2026) |

> **Status:** approved. Implemented in `family-camp-backend/src/main/resources/db/migration` (V1–V11, `R__reporting_views.sql`), generated verbatim from §5 and §9. Applied migrations are immutable: any change is a new migration. Validation is in §13 and §14.3.

---

## 1. Design principles

1. **Two separate concerns:** *inventory reservation* (counters per night × type × pool, hot path, public concurrency) versus *room allocation* (admin-only, per participant per night, manual). They are linked but never conflated.
2. **The database is the last line of defence.** Inventory counters carry `CHECK` constraints, so an overbooking `UPDATE` fails at the database even if application code is wrong. MySQL ≥ 8.0.16 enforces `CHECK`.
3. **"One active row" rules** (one active hold per booking, one active allocation per participant-night, one locked price version, one processed webhook per event ID) are enforced with **stored generated columns + `UNIQUE`**, because MySQL has no partial indexes.
4. **Financial history is insert-only.** Price snapshots are revisioned; an admin edit creates a new revision and never mutates the original.
5. **Attendance and accommodation are structurally independent:** separate reference tables (`camp_date`, `camp_night`) and separate child tables.
6. **No accommodation = no inventory rows.** A participant with `accommodation_type IS NULL` has no night rows, no hold items and touches no counters.
7. **Conventions:** `BIGINT` surrogate keys (never exposed publicly); money in `BIGINT` paise; timestamps `DATETIME(3)` in **UTC** (the JDBC session is forced to UTC); camp dates are `DATE`; enumerations are `VARCHAR` + `CHECK` (portable, readable, easy to extend by migration); `version INT` for optimistic locking on admin-edited rows; no hard deletes of business or financial rows.

---

## 2. Entity overview

```mermaid
erDiagram
    BOOKING ||--|{ PARTICIPANT : contains
    PARTICIPANT ||--|{ PARTICIPANT_ATTENDANCE : "attends (1-3 days)"
    CAMP_DATE ||--o{ PARTICIPANT_ATTENDANCE : ""
    PARTICIPANT ||--o{ PARTICIPANT_ACCOMMODATION_NIGHT : "requests (0-2 nights)"
    CAMP_NIGHT ||--o{ PARTICIPANT_ACCOMMODATION_NIGHT : ""
    BOOKING ||--|{ BOOKING_PRICE_SNAPSHOT : "revisions (1..n)"
    BOOKING_PRICE_SNAPSHOT ||--|{ PARTICIPANT_CHARGE : ""
    PARTICIPANT_CHARGE ||--|{ CHARGE_LINE : ""
    PRICING_VERSION ||--o{ BOOKING_PRICE_SNAPSHOT : priced_by
    BOOKING ||--o{ BOOKING_MODIFICATION : "admin edits"
    BOOKING ||--o{ ACCOMMODATION_HOLD : "checkout attempts"
    ACCOMMODATION_HOLD ||--|{ ACCOMMODATION_HOLD_ITEM : ""
    PARTICIPANT_ACCOMMODATION_NIGHT ||--o{ ACCOMMODATION_HOLD_ITEM : held_by
    INVENTORY_POOL ||--o{ ACCOMMODATION_HOLD_ITEM : counts
    CAMP_NIGHT ||--|{ INVENTORY_POOL : ""
    BUILDING ||--|{ FLOOR : ""
    FLOOR ||--|{ ROOM : ""
    ROOM ||--o{ ROOM_ALLOCATION : ""
    PARTICIPANT_ACCOMMODATION_NIGHT ||--o{ ROOM_ALLOCATION : "allocated (history)"
    BOOKING ||--o{ PAYMENT_ORDER : ""
    PAYMENT_ORDER ||--o{ PAYMENT_TRANSACTION : attempts
    PAYMENT_TRANSACTION ||--o{ PAYMENT_REVIEW_CASE : ""
    PAYMENT_ORDER ||--o{ PAYMENT_RECONCILIATION_LOG : ""
    BOOKING ||--o{ REFUND_RECORD : ""
    BOOKING ||--o{ MANUAL_COLLECTION : ""
    BOOKING ||--o{ EMAIL_OUTBOX : ""
    ADMIN_USER ||--o{ AUDIT_LOG : performs
```

`payment_webhook_event`, `admin_notification`, `security_event`, `camp_settings` and `idempotency_record` are standalone or loosely referenced.

---

## 3. Accommodation and inventory model (the core design)

### 3.1 Pools

Public checkout reserves capacity from an **inventory pool** identified by `(night, accommodation_type, pool_code)`:

| Pool | Type | Who draws from it | Rooms that supply it |
|---|---|---|---|
| `MAT / MALE` | Floor mat | Male adults; children whose chosen dormitory is Men's | Rooms with `gender_policy = 'MALE'` |
| `MAT / FEMALE` | Floor mat | Female adults; children whose chosen dormitory is Women's | Rooms with `gender_policy = 'FEMALE'` |
| `BED / FAMILY` | Bed | Any participant requesting a bed (A2) | Rooms with `gender_policy = 'FAMILY'` (beds only, A4) |

There are two nights, so there are **six pool rows**.

**Mat dormitory (A3).** A participant's mat pool is `participant.mat_dormitory`:
- An adult's dormitory always equals their gender (database CHECK).
- A child (age category `CHILD`) may choose either dormitory, so they can stay with a parent.
- The form asks a child "Men's or Women's dormitory?" **only** when the booking's mat requests include both genders (for example father and mother both on mats). Otherwise the child's dormitory defaults to their own gender.
- The server accepts either dormitory for any child, independently of the other participants, even when no adult in the booking requests a mat (A3 clarification, 22 Dec 2026). Adults are always restricted to their own gender (database CHECK). Admins allocate each child according to the selected dormitory.

Pools are seeded once; their `total_quantity` is maintained by the application whenever rooms change:

`pool.total_quantity = Σ room.<type>_stock over active rooms whose gender_policy matches the pool`

Per D4, a room's stock is configured **once** and counts independently on each night. A room with 10 mats adds 10 to the 15 Jan pool **and** 10 to the 16 Jan pool (20 person-nights, never 20 people on one night).

### 3.2 Counters and the overbooking guarantee

Each pool row has `held`, `paid_unallocated`, `allocated` and `total`, with:

```sql
CHECK (held_quantity + paid_unallocated_quantity + allocated_quantity <= total_quantity)
```

So `available = total − held − paid_unallocated − allocated` can never go negative. Any transaction that would oversell fails with a constraint violation, even under a bug.

### 3.3 Room level

Room-level stock lives **only on `room`** (single source of truth, per D4). Room-level occupancy is derived from `room_allocation` rows. Allocation is admin-only and low-volume, so it serialises on a `SELECT … FOR UPDATE` of the room row and validates by counting active allocations. This drops doc 09's `room_night_capacity` table, which would have duplicated stock per night and risked drift.

### 3.4 State flow of one participant-night

A night row's identity (`participant, night, type, pool`) never changes. A change of type or dormitory cancels the row and inserts a new one, so holds and allocations always point at an unchanging entitlement (§7.8).

```
participant_accommodation_night.status                                pool counter effect
 PENDING ──(checkout: hold item created)──────────────────▶ PENDING         held +1 while the hold is ACTIVE
 PENDING ──(hold expires unpaid)──────────────────────────▶ PENDING         held −1; counts nothing — A8
 PENDING ──(payment captured, booking has an ACTIVE hold)─▶ CONFIRMED       held −1, paid_unallocated +1
 PENDING ──(payment captured, no active hold, all free)───▶ CONFIRMED       paid_unallocated +1   (D10, A9b)
 PENDING ──(payment captured, no active hold, not free)───▶ PAYMENT_REVIEW  counts nothing        (D10, A9b)
 CONFIRMED ──(admin allocates a room)─────────────────────▶ CONFIRMED       paid_unallocated −1, allocated +1
 CONFIRMED ──(allocation released, not reassigned)────────▶ CONFIRMED       allocated −1, paid_unallocated +1
 PAYMENT_REVIEW ──(admin provides accommodation)──────────▶ CONFIRMED       paid_unallocated +1 (only if available)
 PENDING / CONFIRMED / PAYMENT_REVIEW ──(admin cancels or changes type)──▶ CANCELLED   releases whichever counter applies;
                                     a type change also inserts a new row (CONFIRMED, taken from available)
```

Hold status lives on `accommodation_hold`: `ACTIVE → CONVERTED` (paid) `| EXPIRED` (timeout) `| RELEASED` (order creation failed or booking cancelled).

### 3.5 Booking lifecycle: temporary hold versus registration (A8)

A checkout may **hold** accommodation for 5 minutes. A hold is **not** a registration. Only a captured payment, verified by the backend, makes a booking a registration.

| `booking_status` | Situation | Inventory effect | Public lookup (A11) | Registration counts and reports | Admin portal |
|---|---|---|---|---|---|
| `PENDING_PAYMENT` with an `ACTIVE` hold | In checkout | `held` (≤ 5 min) | Hidden | Excluded. Visible only as "held" on the inventory screen | See B2 |
| `PENDING_PAYMENT` without an active hold | Abandoned, failed or not yet retried. **Not registered** | None | Hidden | Excluded | See B2 |
| `CONFIRMED` | Registered | `paid_unallocated` / `allocated` | Shown | Included | Shown |
| `PAYMENT_REVIEW` | Paid, but accommodation could not be re-reserved (D10) | None. All-or-nothing (A9b), so no night of the booking counts | "Payment received – under review" | Reported separately as "paid – under review" (see B3) | Review queue |
| `CANCELLED` | Cancelled by admin | Released | "Cancelled" | Excluded from counts. Included in financial and refund reports | Shown |

Rules:

1. When the hold expires unpaid, its inventory is released exactly once (§7.2). The booking stays `PENDING_PAYMENT` and its night rows stay `PENDING`, counting nothing.
2. **Retry:** the user may pay later through a new checkout attempt on the same booking (booking reference and mobile). A retry needs fresh availability and creates a new hold and a new `payment_order` attempt (§7.4). Whether a retry is allowed after registration closes is decision B1.
3. A captured payment that arrives late follows A9 and A9b (§7.5).
4. Every report and view selects registrations by `booking_status IN ('CONFIRMED','PAYMENT_REVIEW')`, never by the existence of a booking row (§9).
5. `booking.payment_status` tracks the latest attempt: `NOT_INITIATED → PENDING` (order created) `→ PAID`, or `FAILED` (a retry is possible).

---

## 4. Migration order

| File | Contents | Depends on |
|---|---|---|
| `V1__admin_security_audit.sql` | `admin_user`, `admin_password_reset_token`, `audit_log`, `security_event`, `admin_notification` | — |
| `V2__camp_settings_and_pricing.sql` | `camp_date`, `camp_night`, `camp_settings`, `pricing_version` | V1 |
| `V3__accommodation_structure_and_inventory.sql` | `building`, `floor`, `room`, `inventory_pool` | V2 |
| `V4__bookings_and_participants.sql` | `booking`, `participant`, `participant_attendance`, `participant_accommodation_night`, `idempotency_record` | V2 |
| `V5__price_snapshots_and_modifications.sql` | `booking_price_snapshot`, `participant_charge`, `charge_line`, `booking_modification` | V4 |
| `V6__inventory_holds.sql` | `accommodation_hold`, `accommodation_hold_item` | V3, V4 |
| `V7__payments.sql` | `payment_order`, `payment_transaction`, `payment_webhook_event`, `payment_reconciliation_log`, `payment_review_case` | V4, V6 |
| `V8__room_allocation.sql` | `room_allocation` | V3, V4 |
| `V9__refunds_and_manual_collections.sql` | `refund_record`, `manual_collection` | V5, V7 |
| `V10__email_outbox.sql` | `email_outbox` | V4 |
| `V11__seed_reference_data.sql` | camp dates/nights, default settings, six pool rows (total 0), DRAFT pricing with the approved initial values | V2, V3 |
| `R__reporting_views.sql` | Repeatable migration: reporting views (§9) | all |

All tables, including R2 features, are created in R1 so that no structural migration is needed during the live registration period. **No admin user is seeded** by migration; the first admin is bootstrapped once from environment variables by an application runner that refuses to run if any admin exists.

Every `CREATE TABLE` below ends with `ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci`, omitted here for brevity.

---

## 5. DDL

### V1 — Admin, security and audit

```sql
CREATE TABLE admin_user (
  id                   BIGINT       NOT NULL AUTO_INCREMENT,
  username             VARCHAR(64)  NOT NULL,
  display_name         VARCHAR(100) NOT NULL,
  email                VARCHAR(254) NULL,
  password_hash        VARCHAR(255) NOT NULL,              -- BCrypt/Argon2id; never plaintext
  role                 VARCHAR(16)  NOT NULL DEFAULT 'ADMIN',
  status               VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE',
  failed_login_count   INT          NOT NULL DEFAULT 0,
  locked_until         DATETIME(3)  NULL,
  password_changed_at  DATETIME(3)  NOT NULL,
  last_login_at        DATETIME(3)  NULL,
  created_at           DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at           DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  version              INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_admin_user_username (username),
  CONSTRAINT ck_admin_user_role   CHECK (role IN ('ADMIN')),                  -- D14: one role in V1
  CONSTRAINT ck_admin_user_status CHECK (status IN ('ACTIVE','DISABLED')),
  CONSTRAINT ck_admin_user_failed CHECK (failed_login_count >= 0)
);

CREATE TABLE admin_password_reset_token (              -- see assumption A10
  id             BIGINT      NOT NULL AUTO_INCREMENT,
  admin_user_id  BIGINT      NOT NULL,
  token_hash     CHAR(64)    NOT NULL,                 -- SHA-256 of a random token; raw token never stored
  created_at     DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  expires_at     DATETIME(3) NOT NULL,
  used_at        DATETIME(3) NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_reset_token_hash (token_hash),
  KEY ix_reset_token_admin (admin_user_id),
  CONSTRAINT fk_reset_token_admin FOREIGN KEY (admin_user_id) REFERENCES admin_user (id)
);

CREATE TABLE audit_log (                               -- append-only (see §8.4)
  id              BIGINT        NOT NULL AUTO_INCREMENT,
  occurred_at     DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  actor_type      VARCHAR(16)   NOT NULL,
  admin_user_id   BIGINT        NULL,
  action          VARCHAR(64)   NOT NULL,   -- e.g. BOOKING_MODIFIED, ROOM_ALLOCATED, REGISTRATION_WINDOW_CHANGED,
                                            --      PRICING_LOCKED, ROOM_STOCK_CHANGED, REFUND_RECORDED, REPORT_EXPORTED
  entity_type     VARCHAR(64)   NOT NULL,
  entity_id       VARCHAR(64)   NULL,
  booking_id      BIGINT        NULL,       -- no FK on purpose: audit rows must outlive any business row
  reason          VARCHAR(1000) NULL,
  before_data     JSON          NULL,       -- safe fields only; never secrets/passwords
  after_data      JSON          NULL,
  request_id      VARCHAR(40)   NULL,
  client_ip_hash  CHAR(64)      NULL,
  PRIMARY KEY (id),
  KEY ix_audit_entity (entity_type, entity_id),
  KEY ix_audit_booking (booking_id),
  KEY ix_audit_actor_time (admin_user_id, occurred_at),
  KEY ix_audit_action_time (action, occurred_at),
  KEY ix_audit_time (occurred_at),
  CONSTRAINT fk_audit_admin FOREIGN KEY (admin_user_id) REFERENCES admin_user (id),
  CONSTRAINT ck_audit_actor CHECK (actor_type IN ('ADMIN','SYSTEM','PUBLIC')),
  CONSTRAINT ck_audit_admin_actor CHECK (actor_type <> 'ADMIN' OR admin_user_id IS NOT NULL)
);

CREATE TABLE security_event (                          -- abuse monitoring; no raw mobile numbers stored
  id              BIGINT       NOT NULL AUTO_INCREMENT,
  occurred_at     DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  event_type      VARCHAR(40)  NOT NULL,
  client_ip_hash  CHAR(64)     NULL,
  subject_hash    CHAR(64)     NULL,                    -- HMAC(normalised mobile or username, server key)
  detail          VARCHAR(255) NULL,
  PRIMARY KEY (id),
  KEY ix_secevt_type_time (event_type, occurred_at),
  KEY ix_secevt_ip_time (client_ip_hash, occurred_at),
  KEY ix_secevt_subject_time (subject_hash, occurred_at),
  CONSTRAINT ck_secevt_type CHECK (event_type IN (
    'ADMIN_LOGIN_SUCCEEDED','ADMIN_LOGIN_FAILED','ADMIN_ACCOUNT_LOCKED',
    'LOOKUP_MATCH','LOOKUP_NO_MATCH','LOOKUP_RATE_LIMITED',
    'BOOKING_RATE_LIMITED','WEBHOOK_SIGNATURE_INVALID'))
);

CREATE TABLE admin_notification (                      -- D10 in-portal notifications (shared admin queue)
  id                   BIGINT        NOT NULL AUTO_INCREMENT,
  created_at           DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  notification_type    VARCHAR(48)   NOT NULL,
  severity             VARCHAR(16)   NOT NULL,
  title                VARCHAR(200)  NOT NULL,
  message              VARCHAR(1000) NOT NULL,          -- booking reference only; no mobile/email
  booking_id           BIGINT        NULL,
  related_entity_type  VARCHAR(64)   NULL,
  related_entity_id    VARCHAR(64)   NULL,
  dedupe_key           VARCHAR(150)  NULL,              -- prevents repeat notifications for the same issue
  status               VARCHAR(16)   NOT NULL DEFAULT 'OPEN',
  acknowledged_by      BIGINT        NULL,
  acknowledged_at      DATETIME(3)   NULL,
  resolved_at          DATETIME(3)   NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_notification_dedupe (dedupe_key),
  KEY ix_notification_status_time (status, created_at),
  KEY ix_notification_booking (booking_id),
  CONSTRAINT fk_notification_ack_admin FOREIGN KEY (acknowledged_by) REFERENCES admin_user (id),
  CONSTRAINT ck_notification_type CHECK (notification_type IN (
    'LATE_PAYMENT_REVIEW','PAYMENT_AFTER_REGISTRATION_CLOSE','PAYMENT_AMOUNT_MISMATCH','DUPLICATE_PAYMENT','WEBHOOK_FAILURE',
    'UNMATCHED_PAYMENT','CANCELLED_BOOKING_PAYMENT',
    'STALE_PENDING_PAYMENT','INVENTORY_DISCREPANCY','EMAIL_FAILURE','DUPLICATE_PARTICIPANT_SUSPECTED')),
  CONSTRAINT ck_notification_severity CHECK (severity IN ('INFO','WARNING','CRITICAL')),
  CONSTRAINT ck_notification_status CHECK (status IN ('OPEN','ACKNOWLEDGED','RESOLVED'))
);
```

### V2 — Camp settings and pricing

```sql
CREATE TABLE camp_date (                               -- attendance days (15, 16, 17 Jan)
  camp_date   DATE     NOT NULL,
  sort_order  TINYINT  NOT NULL,
  PRIMARY KEY (camp_date)
);

CREATE TABLE camp_night (                              -- accommodation nights (15, 16 Jan); separate from camp_date
  night_date  DATE     NOT NULL,
  sort_order  TINYINT  NOT NULL,
  PRIMARY KEY (night_date)
);

CREATE TABLE camp_settings (                           -- singleton row (id = 1)
  id                      TINYINT      NOT NULL,
  event_name              VARCHAR(100) NOT NULL,
  registration_opens_at   DATETIME(3)  NOT NULL,       -- UTC instant; admin edits in IST (D1)
  registration_closes_at  DATETIME(3)  NOT NULL,       -- UTC instant, exclusive (see A7)
  registration_mode       VARCHAR(24)  NOT NULL DEFAULT 'SCHEDULED',
  mode_reason             VARCHAR(500) NULL,
  public_help_phone       VARCHAR(20)  NULL,           -- content pending from organiser
  public_help_email       VARCHAR(254) NULL,
  terms_version           VARCHAR(32)  NULL,           -- version users must accept (FR-PUB-10)
  updated_at              DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  updated_by              BIGINT       NULL,
  version                 INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  CONSTRAINT fk_settings_updated_by FOREIGN KEY (updated_by) REFERENCES admin_user (id),
  CONSTRAINT ck_settings_singleton CHECK (id = 1),
  CONSTRAINT ck_settings_window CHECK (registration_closes_at > registration_opens_at),
  -- SCHEDULED = open while opens_at <= now < closes_at; PAUSED = temporarily closed; CLOSED_PERMANENTLY = see A6
  CONSTRAINT ck_settings_mode CHECK (registration_mode IN ('SCHEDULED','PAUSED','CLOSED_PERMANENTLY'))
);

CREATE TABLE pricing_version (
  id                             BIGINT      NOT NULL AUTO_INCREMENT,
  version_label                  VARCHAR(50) NOT NULL,
  status                         VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
  child_max_age                  TINYINT     NOT NULL DEFAULT 12,     -- 0..12 = CHILD, 13+ = ADULT
  adult_registration_fee_paise   BIGINT      NOT NULL,
  child_registration_fee_paise   BIGINT      NOT NULL,
  bed_gross_per_night_paise      BIGINT      NOT NULL,
  bed_subsidy_per_night_paise    BIGINT      NOT NULL,
  mat_gross_per_night_paise      BIGINT      NOT NULL,
  mat_subsidy_per_night_paise    BIGINT      NOT NULL,
  locked_at                      DATETIME(3) NULL,
  locked_by                      BIGINT      NULL,
  locked_flag                    TINYINT GENERATED ALWAYS AS (CASE WHEN status = 'LOCKED' THEN 1 END) STORED,
  created_at                     DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at                     DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  version                        INT         NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_pricing_label (version_label),
  UNIQUE KEY uk_pricing_single_locked (locked_flag),                  -- at most one LOCKED (published) version
  CONSTRAINT fk_pricing_locked_by FOREIGN KEY (locked_by) REFERENCES admin_user (id),
  CONSTRAINT ck_pricing_status CHECK (status IN ('DRAFT','LOCKED')),
  CONSTRAINT ck_pricing_lock_consistent CHECK ((status = 'LOCKED') = (locked_at IS NOT NULL)),
  CONSTRAINT ck_pricing_child_age CHECK (child_max_age BETWEEN 0 AND 120),
  CONSTRAINT ck_pricing_nonneg CHECK (adult_registration_fee_paise >= 0 AND child_registration_fee_paise >= 0
       AND bed_gross_per_night_paise >= 0 AND bed_subsidy_per_night_paise >= 0
       AND mat_gross_per_night_paise >= 0 AND mat_subsidy_per_night_paise >= 0),
  CONSTRAINT ck_pricing_bed_subsidy CHECK (bed_subsidy_per_night_paise <= bed_gross_per_night_paise),
  CONSTRAINT ck_pricing_mat_subsidy CHECK (mat_subsidy_per_night_paise <= mat_gross_per_night_paise)
);
```

### V3 — Accommodation structure and inventory pools

```sql
CREATE TABLE building (
  id          BIGINT       NOT NULL AUTO_INCREMENT,
  name        VARCHAR(100) NOT NULL,
  notes       VARCHAR(500) NULL,
  active      BOOLEAN      NOT NULL DEFAULT TRUE,
  sort_order  INT          NOT NULL DEFAULT 0,
  created_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  version     INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_building_name (name)
);

CREATE TABLE floor (
  id           BIGINT      NOT NULL AUTO_INCREMENT,
  building_id  BIGINT      NOT NULL,
  name         VARCHAR(50) NOT NULL,
  active       BOOLEAN     NOT NULL DEFAULT TRUE,
  sort_order   INT         NOT NULL DEFAULT 0,
  created_at   DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at   DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  version      INT         NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_floor_name (building_id, name),
  CONSTRAINT fk_floor_building FOREIGN KEY (building_id) REFERENCES building (id)
);

CREATE TABLE room (
  id                 BIGINT       NOT NULL AUTO_INCREMENT,
  floor_id           BIGINT       NOT NULL,
  room_code          VARCHAR(30)  NOT NULL,
  gender_policy      VARCHAR(16)  NOT NULL,
  physical_capacity  INT          NOT NULL,
  bed_stock          INT          NOT NULL DEFAULT 0,   -- configured once; applies to EACH night (D4)
  mat_stock          INT          NOT NULL DEFAULT 0,   -- configured once; applies to EACH night (D4)
  active             BOOLEAN      NOT NULL DEFAULT TRUE,
  notes              VARCHAR(500) NULL,
  created_at         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  version            INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_room_code (floor_id, room_code),
  KEY ix_room_policy_active (gender_policy, active),
  CONSTRAINT fk_room_floor FOREIGN KEY (floor_id) REFERENCES floor (id),
  CONSTRAINT ck_room_policy CHECK (gender_policy IN ('MALE','FEMALE','FAMILY')),
  CONSTRAINT ck_room_nonneg CHECK (physical_capacity >= 0 AND bed_stock >= 0 AND mat_stock >= 0),
  CONSTRAINT ck_room_capacity CHECK (bed_stock + mat_stock <= physical_capacity),          -- D3/D4
  CONSTRAINT ck_room_beds_family_only CHECK (gender_policy = 'FAMILY' OR bed_stock = 0),   -- men's/women's: mats only
  CONSTRAINT ck_room_family_beds_only CHECK (gender_policy <> 'FAMILY' OR mat_stock = 0)   -- A4: family rooms: beds only
);

CREATE TABLE inventory_pool (
  id                          BIGINT      NOT NULL AUTO_INCREMENT,
  night_date                  DATE        NOT NULL,
  accommodation_type          VARCHAR(8)  NOT NULL,
  pool_code                   VARCHAR(16) NOT NULL,
  total_quantity              INT         NOT NULL DEFAULT 0,   -- Σ matching active room stock
  held_quantity               INT         NOT NULL DEFAULT 0,   -- active 5-minute holds
  paid_unallocated_quantity   INT         NOT NULL DEFAULT 0,   -- paid, awaiting manual room allocation
  allocated_quantity          INT         NOT NULL DEFAULT 0,   -- active room allocations
  available_quantity          INT GENERATED ALWAYS AS
      (total_quantity - held_quantity - paid_unallocated_quantity - allocated_quantity) VIRTUAL,
  updated_at                  DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  version                     INT         NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_pool (night_date, accommodation_type, pool_code),
  UNIQUE KEY uk_pool_identity (id, night_date, accommodation_type, pool_code),   -- target of hold-item composite FK
  CONSTRAINT fk_pool_night FOREIGN KEY (night_date) REFERENCES camp_night (night_date),
  CONSTRAINT ck_pool_type CHECK (accommodation_type IN ('BED','MAT')),
  CONSTRAINT ck_pool_code CHECK (pool_code IN ('MALE','FEMALE','FAMILY')),
  CONSTRAINT ck_pool_combo CHECK ((accommodation_type = 'BED' AND pool_code = 'FAMILY')
                               OR  accommodation_type = 'MAT'),
  CONSTRAINT ck_pool_nonneg CHECK (total_quantity >= 0 AND held_quantity >= 0
                               AND paid_unallocated_quantity >= 0 AND allocated_quantity >= 0),
  CONSTRAINT ck_pool_no_overbooking CHECK
      (held_quantity + paid_unallocated_quantity + allocated_quantity <= total_quantity)     -- THE guarantee
);
```

### V4 — Bookings and participants

```sql
CREATE TABLE booking (
  id                            BIGINT       NOT NULL AUTO_INCREMENT,
  public_reference              VARCHAR(16)  NOT NULL,        -- random, non-sequential, e.g. FC27-7K4M9P
  primary_mobile                VARCHAR(16)  NOT NULL,        -- normalised E.164, e.g. +919876543210
  additional_mobile             VARCHAR(16)  NULL,            -- alternative contact number only (decision 3)
  email                         VARCHAR(254) NULL,
  preferred_language            CHAR(2)      NOT NULL DEFAULT 'en',   -- UI language; emails are English only
  booking_status                VARCHAR(24)  NOT NULL DEFAULT 'PENDING_PAYMENT',
  payment_status                VARCHAR(24)  NOT NULL DEFAULT 'NOT_INITIATED',  -- kept separate from booking_status
  pricing_version_id            BIGINT       NOT NULL,
  current_price_revision        INT          NOT NULL DEFAULT 1,
  registration_total_paise      BIGINT       NOT NULL,        -- current totals (= latest snapshot revision)
  accommodation_gross_paise     BIGINT       NOT NULL,
  accommodation_subsidy_paise   BIGINT       NOT NULL,
  payable_total_paise           BIGINT       NOT NULL,
  terms_version                 VARCHAR(32)  NOT NULL,
  terms_accepted_at             DATETIME(3)  NOT NULL,
  created_at                    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at                    DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  confirmed_at                  DATETIME(3)  NULL,
  cancelled_at                  DATETIME(3)  NULL,
  version                       INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_booking_reference (public_reference),
  KEY ix_booking_mobile (primary_mobile, created_at),          -- public lookup; NOT unique (many bookings per number)
  KEY ix_booking_status (booking_status, created_at),
  KEY ix_booking_payment_status (payment_status),
  KEY ix_booking_created (created_at),
  CONSTRAINT fk_booking_pricing FOREIGN KEY (pricing_version_id) REFERENCES pricing_version (id),
  CONSTRAINT ck_booking_mobile CHECK (REGEXP_LIKE(primary_mobile, '^\\+[1-9][0-9]{7,14}$')),
  CONSTRAINT ck_booking_alt_mobile CHECK (additional_mobile IS NULL
                                       OR REGEXP_LIKE(additional_mobile, '^\\+[1-9][0-9]{7,14}$')),
  CONSTRAINT ck_booking_language CHECK (preferred_language IN ('en','ta')),
  -- A8: an unpaid booking reserves nothing, so no EXPIRED state is needed; it stays PENDING_PAYMENT
  CONSTRAINT ck_booking_status CHECK (booking_status IN
      ('PENDING_PAYMENT','CONFIRMED','PAYMENT_REVIEW','CANCELLED')),
  CONSTRAINT ck_booking_payment_status CHECK (payment_status IN
      ('NOT_INITIATED','PENDING','PAID','FAILED','PARTIALLY_REFUNDED','REFUNDED')),
  CONSTRAINT ck_booking_amounts CHECK (registration_total_paise >= 0 AND accommodation_gross_paise >= 0
      AND accommodation_subsidy_paise >= 0 AND accommodation_subsidy_paise <= accommodation_gross_paise),
  CONSTRAINT ck_booking_payable CHECK (payable_total_paise =
      registration_total_paise + accommodation_gross_paise - accommodation_subsidy_paise),
  CONSTRAINT ck_booking_revision CHECK (current_price_revision >= 1)
);

CREATE TABLE participant (
  id                        BIGINT       NOT NULL AUTO_INCREMENT,
  booking_id                BIGINT       NOT NULL,
  sort_order                SMALLINT     NOT NULL,
  full_name                 VARCHAR(100) NOT NULL,
  entered_age               SMALLINT     NOT NULL,      -- as entered; never derived from DOB
  age_category              VARCHAR(8)   NOT NULL,      -- current classification; snapshot copy lives in participant_charge
  gender                    VARCHAR(8)   NOT NULL,      -- A1: MALE / FEMALE
  church_name               VARCHAR(150) NOT NULL,
  place                     VARCHAR(100) NOT NULL,
  accommodation_type        VARCHAR(8)   NULL,          -- NULL = no accommodation (D8); same type for all nights (decision 4)
  mat_dormitory             VARCHAR(8)   NULL,          -- A3: MAT only; adults = own gender; children may choose
  accommodation_preference  VARCHAR(500) NULL,          -- request only, never guaranteed
  participant_status        VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE',
  created_at                DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at                DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  cancelled_at              DATETIME(3)  NULL,
  version                   INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_participant_order (booking_id, sort_order),
  KEY ix_participant_name (full_name),                  -- admin search + duplicate warnings (D6)
  KEY ix_participant_church_place (church_name, place),
  CONSTRAINT fk_participant_booking FOREIGN KEY (booking_id) REFERENCES booking (id),
  CONSTRAINT ck_participant_age CHECK (entered_age BETWEEN 0 AND 120),
  CONSTRAINT ck_participant_category CHECK (age_category IN ('CHILD','ADULT')),
  CONSTRAINT ck_participant_gender CHECK (gender IN ('MALE','FEMALE')),
  CONSTRAINT ck_participant_accom_type CHECK (accommodation_type IS NULL OR accommodation_type IN ('BED','MAT')),
  CONSTRAINT ck_participant_dorm_values CHECK (mat_dormitory IS NULL OR mat_dormitory IN ('MALE','FEMALE')),
  CONSTRAINT ck_participant_dorm_iff_mat CHECK ((COALESCE(accommodation_type, '') = 'MAT') = (mat_dormitory IS NOT NULL)),
  CONSTRAINT ck_participant_adult_dorm CHECK (age_category = 'CHILD' OR mat_dormitory IS NULL OR mat_dormitory = gender),
  CONSTRAINT ck_participant_category_age CHECK ((age_category = 'CHILD') = (entered_age <= 12)),  -- see note below
  CONSTRAINT ck_participant_status CHECK (participant_status IN ('ACTIVE','CANCELLED'))
);
-- Note: ck_participant_category_age hard-codes the approved 0–12 child rule as a safety net.
-- pricing_version.child_max_age remains the configured value used by the pricing service; if the
-- organiser ever changes the age rule before launch, this CHECK is changed by migration at the same time.

CREATE TABLE participant_attendance (                 -- actual attendance days; independent of nights
  participant_id  BIGINT NOT NULL,
  camp_date       DATE   NOT NULL,
  PRIMARY KEY (participant_id, camp_date),
  KEY ix_attendance_date (camp_date),
  CONSTRAINT fk_attendance_participant FOREIGN KEY (participant_id) REFERENCES participant (id),
  CONSTRAINT fk_attendance_date FOREIGN KEY (camp_date) REFERENCES camp_date (camp_date)
);

CREATE TABLE participant_accommodation_night (        -- one row per requested night = the "entitlement"
  id                  BIGINT      NOT NULL AUTO_INCREMENT,
  participant_id      BIGINT      NOT NULL,
  night_date          DATE        NOT NULL,
  accommodation_type  VARCHAR(8)  NOT NULL,             -- immutable; a type change cancels this row and inserts a new one
  pool_code           VARCHAR(16) NOT NULL,             -- immutable; MALE/FEMALE for MAT, FAMILY for BED
  status              VARCHAR(24) NOT NULL DEFAULT 'PENDING',
  live_flag           TINYINT GENERATED ALWAYS AS (CASE WHEN status <> 'CANCELLED' THEN 1 END) STORED,
  created_at          DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at          DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  version             INT         NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_accom_night_live (participant_id, night_date, live_flag),   -- one non-cancelled row per participant-night
  UNIQUE KEY uk_accom_night_pool_identity (id, night_date, accommodation_type, pool_code),            -- hold-item FK target
  UNIQUE KEY uk_accom_night_identity (id, participant_id, night_date, accommodation_type, pool_code), -- allocation FK target
  KEY ix_accom_night_pool_status (night_date, accommodation_type, pool_code, status),
  CONSTRAINT fk_accom_night_participant FOREIGN KEY (participant_id) REFERENCES participant (id),
  CONSTRAINT fk_accom_night_night FOREIGN KEY (night_date) REFERENCES camp_night (night_date),
  CONSTRAINT ck_accom_night_type CHECK (accommodation_type IN ('BED','MAT')),
  -- pool_code for MAT = participant.mat_dormitory (service-enforced; cross-table)
  CONSTRAINT ck_accom_night_combo CHECK ((accommodation_type = 'BED' AND pool_code = 'FAMILY')
                                      OR (accommodation_type = 'MAT' AND pool_code IN ('MALE','FEMALE'))),
  CONSTRAINT ck_accom_night_status CHECK (status IN
      ('PENDING','CONFIRMED','PAYMENT_REVIEW','CANCELLED'))
);

CREATE TABLE idempotency_record (                     -- Idempotency-Key for booking creation, refund records, etc.
  id                BIGINT      NOT NULL AUTO_INCREMENT,
  scope             VARCHAR(32) NOT NULL,             -- CREATE_BOOKING, RECORD_REFUND, ...
  idempotency_key   VARCHAR(64) NOT NULL,
  request_hash      CHAR(64)    NOT NULL,             -- same key + different body => rejected
  booking_id        BIGINT      NULL,
  created_at        DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  expires_at        DATETIME(3) NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_idempotency (scope, idempotency_key),
  KEY ix_idempotency_expiry (expires_at),
  CONSTRAINT fk_idempotency_booking FOREIGN KEY (booking_id) REFERENCES booking (id)
);
```

### V5 — Price snapshots and admin modifications

```sql
CREATE TABLE booking_price_snapshot (                 -- insert-only; revision 1 = original booking price
  id                            BIGINT      NOT NULL AUTO_INCREMENT,
  booking_id                    BIGINT      NOT NULL,
  revision_no                   INT         NOT NULL,
  reason_code                   VARCHAR(24) NOT NULL,
  pricing_version_id            BIGINT      NOT NULL,
  registration_total_paise      BIGINT      NOT NULL,
  accommodation_gross_paise     BIGINT      NOT NULL,
  accommodation_subsidy_paise   BIGINT      NOT NULL,
  payable_total_paise           BIGINT      NOT NULL,
  created_at                    DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  created_by_admin_id           BIGINT      NULL,     -- NULL for the original public booking
  PRIMARY KEY (id),
  UNIQUE KEY uk_snapshot_revision (booking_id, revision_no),
  CONSTRAINT fk_snapshot_booking FOREIGN KEY (booking_id) REFERENCES booking (id),
  CONSTRAINT fk_snapshot_pricing FOREIGN KEY (pricing_version_id) REFERENCES pricing_version (id),
  CONSTRAINT fk_snapshot_admin FOREIGN KEY (created_by_admin_id) REFERENCES admin_user (id),
  CONSTRAINT ck_snapshot_reason CHECK (reason_code IN ('ORIGINAL','ADMIN_MODIFICATION')),
  CONSTRAINT ck_snapshot_original CHECK ((revision_no = 1) = (reason_code = 'ORIGINAL')),
  CONSTRAINT ck_snapshot_payable CHECK (payable_total_paise =
      registration_total_paise + accommodation_gross_paise - accommodation_subsidy_paise),
  CONSTRAINT ck_snapshot_nonneg CHECK (registration_total_paise >= 0 AND accommodation_gross_paise >= 0
      AND accommodation_subsidy_paise >= 0 AND accommodation_subsidy_paise <= accommodation_gross_paise)
);

CREATE TABLE participant_charge (                     -- per participant within one snapshot revision
  id                            BIGINT      NOT NULL AUTO_INCREMENT,
  snapshot_id                   BIGINT      NOT NULL,
  participant_id                BIGINT      NOT NULL,
  entered_age                   SMALLINT    NOT NULL,     -- age as priced (survives later corrections)
  age_category                  VARCHAR(8)  NOT NULL,
  accommodation_type            VARCHAR(8)  NULL,
  night_count                   TINYINT     NOT NULL,
  registration_fee_paise        BIGINT      NOT NULL,
  accommodation_gross_paise     BIGINT      NOT NULL,
  accommodation_subsidy_paise   BIGINT      NOT NULL,
  accommodation_net_paise       BIGINT      NOT NULL,
  participant_payable_paise     BIGINT      NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_charge_participant (snapshot_id, participant_id),
  KEY ix_charge_participant (participant_id),
  CONSTRAINT fk_charge_snapshot FOREIGN KEY (snapshot_id) REFERENCES booking_price_snapshot (id),
  CONSTRAINT fk_charge_participant FOREIGN KEY (participant_id) REFERENCES participant (id),
  CONSTRAINT ck_charge_category CHECK (age_category IN ('CHILD','ADULT')),
  CONSTRAINT ck_charge_nights CHECK (night_count BETWEEN 0 AND 2),
  CONSTRAINT ck_charge_type_nights CHECK ((accommodation_type IS NULL) = (night_count = 0)),
  CONSTRAINT ck_charge_net CHECK (accommodation_net_paise = accommodation_gross_paise - accommodation_subsidy_paise),
  CONSTRAINT ck_charge_payable CHECK (participant_payable_paise = registration_fee_paise + accommodation_net_paise),
  CONSTRAINT ck_charge_nonneg CHECK (registration_fee_paise >= 0 AND accommodation_subsidy_paise >= 0
      AND accommodation_subsidy_paise <= accommodation_gross_paise)
);

CREATE TABLE charge_line (                            -- itemised: 1 registration line + 1 line per night
  id                    BIGINT      NOT NULL AUTO_INCREMENT,
  participant_charge_id BIGINT      NOT NULL,
  line_type             VARCHAR(16) NOT NULL,
  night_date            DATE        NULL,
  accommodation_type    VARCHAR(8)  NULL,
  gross_paise           BIGINT      NOT NULL,
  subsidy_paise         BIGINT      NOT NULL,
  net_paise             BIGINT      NOT NULL,
  PRIMARY KEY (id),
  KEY ix_line_charge (participant_charge_id),
  KEY ix_line_night_type (night_date, accommodation_type),   -- subsidy-by-night reporting
  CONSTRAINT fk_line_charge FOREIGN KEY (participant_charge_id) REFERENCES participant_charge (id),
  CONSTRAINT fk_line_night FOREIGN KEY (night_date) REFERENCES camp_night (night_date),
  CONSTRAINT ck_line_type CHECK (line_type IN ('REGISTRATION','ACCOMMODATION')),
  CONSTRAINT ck_line_shape CHECK (
       (line_type = 'REGISTRATION'  AND night_date IS NULL     AND accommodation_type IS NULL AND subsidy_paise = 0)
    OR (line_type = 'ACCOMMODATION' AND night_date IS NOT NULL AND accommodation_type IN ('BED','MAT'))),
  CONSTRAINT ck_line_net CHECK (net_paise = gross_paise - subsidy_paise AND subsidy_paise >= 0
                                AND subsidy_paise <= gross_paise)
);

CREATE TABLE booking_modification (                   -- D9: every admin change, with financial difference
  id                     BIGINT        NOT NULL AUTO_INCREMENT,
  booking_id             BIGINT        NOT NULL,
  modification_type      VARCHAR(32)   NOT NULL,
  reason                 VARCHAR(1000) NOT NULL,      -- mandatory (D9)
  previous_revision_no   INT           NOT NULL,
  new_revision_no        INT           NULL,          -- NULL when no price change (e.g. name spelling)
  previous_payable_paise BIGINT        NOT NULL,
  revised_payable_paise  BIGINT        NOT NULL,
  difference_paise       BIGINT GENERATED ALWAYS AS (revised_payable_paise - previous_payable_paise) STORED,
  settlement_status      VARCHAR(24)   NOT NULL,
  settled_at             DATETIME(3)   NULL,
  settled_by             BIGINT        NULL,
  settlement_note        VARCHAR(500)  NULL,
  modified_by            BIGINT        NOT NULL,
  created_at             DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  version                INT           NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_modification_id_booking (id, booking_id),   -- target of refund/collection composite FKs
  KEY ix_modification_booking (booking_id, created_at),
  KEY ix_modification_settlement (settlement_status),
  CONSTRAINT fk_modification_booking FOREIGN KEY (booking_id) REFERENCES booking (id),
  CONSTRAINT fk_modification_admin FOREIGN KEY (modified_by) REFERENCES admin_user (id),
  CONSTRAINT fk_modification_settled_by FOREIGN KEY (settled_by) REFERENCES admin_user (id),
  CONSTRAINT ck_modification_type CHECK (modification_type IN
      ('EDIT','CANCEL_PARTICIPANTS','CANCEL_BOOKING','PAYMENT_REVIEW_RESOLUTION')),
  CONSTRAINT ck_modification_settlement CHECK (settlement_status IN
      ('NOT_REQUIRED','PENDING_COLLECTION','PENDING_REFUND','SETTLED','WAIVED')),
  -- a non-zero difference can never be silently "not required"; zero difference needs nothing
  CONSTRAINT ck_modification_settlement_rule CHECK (
       (difference_paise = 0 AND settlement_status = 'NOT_REQUIRED')
    OR (difference_paise > 0 AND settlement_status IN ('PENDING_COLLECTION','SETTLED','WAIVED'))
    OR (difference_paise < 0 AND settlement_status IN ('PENDING_REFUND','SETTLED','WAIVED')))
);
```

### V6 — Five-minute inventory holds

```sql
CREATE TABLE accommodation_hold (                     -- one per checkout attempt that requests accommodation
  id                 BIGINT      NOT NULL AUTO_INCREMENT,
  booking_id         BIGINT      NOT NULL,
  status             VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
  created_at         DATETIME(3) NOT NULL,             -- server time
  expires_at         DATETIME(3) NOT NULL,             -- created_at + 5 min (configurable, default 5)
  closed_at          DATETIME(3) NULL,
  close_reason       VARCHAR(32) NULL,
  active_booking_id  BIGINT GENERATED ALWAYS AS (CASE WHEN status = 'ACTIVE' THEN booking_id END) STORED,
  version            INT         NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_hold_one_active_per_booking (active_booking_id),
  UNIQUE KEY uk_hold_id_booking (id, booking_id),      -- target of payment_order composite FK
  KEY ix_hold_status_expiry (status, expires_at),      -- expiry worker scan
  KEY ix_hold_booking (booking_id),
  CONSTRAINT fk_hold_booking FOREIGN KEY (booking_id) REFERENCES booking (id),
  CONSTRAINT ck_hold_status CHECK (status IN ('ACTIVE','CONVERTED','EXPIRED','RELEASED')),
  CONSTRAINT ck_hold_expiry CHECK (expires_at > created_at),
  CONSTRAINT ck_hold_closed CHECK ((status = 'ACTIVE') = (closed_at IS NULL)),
  CONSTRAINT ck_hold_close_reason CHECK (
       (status = 'ACTIVE'    AND close_reason IS NULL)
    OR (status = 'CONVERTED' AND close_reason = 'PAID')
    OR (status = 'EXPIRED'   AND close_reason = 'TIMEOUT')
    OR (status = 'RELEASED'  AND close_reason IN ('ORDER_CREATION_FAILED','BOOKING_CANCELLED')))
);

CREATE TABLE accommodation_hold_item (                -- one per participant-night held
  id                      BIGINT      NOT NULL AUTO_INCREMENT,
  hold_id                 BIGINT      NOT NULL,
  accommodation_night_id  BIGINT      NOT NULL,       -- participant_accommodation_night.id
  night_date              DATE        NOT NULL,       -- copied from the night row; FK-checked below
  accommodation_type      VARCHAR(8)  NOT NULL,
  pool_code               VARCHAR(16) NOT NULL,
  inventory_pool_id       BIGINT      NOT NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_hold_item (hold_id, accommodation_night_id),
  KEY ix_hold_item_pool (inventory_pool_id, night_date, accommodation_type, pool_code),
  KEY ix_hold_item_night (accommodation_night_id, night_date, accommodation_type, pool_code),
  CONSTRAINT fk_hold_item_hold FOREIGN KEY (hold_id) REFERENCES accommodation_hold (id),
  -- The two composite FKs guarantee that the item counts against exactly the pool its entitlement belongs to.
  CONSTRAINT fk_hold_item_night FOREIGN KEY (accommodation_night_id, night_date, accommodation_type, pool_code)
      REFERENCES participant_accommodation_night (id, night_date, accommodation_type, pool_code),
  CONSTRAINT fk_hold_item_pool FOREIGN KEY (inventory_pool_id, night_date, accommodation_type, pool_code)
      REFERENCES inventory_pool (id, night_date, accommodation_type, pool_code)
);
```

### V7 — Razorpay payments, webhooks, reconciliation, review

```sql
CREATE TABLE payment_order (
  id                     BIGINT      NOT NULL AUTO_INCREMENT,
  booking_id             BIGINT      NOT NULL,
  attempt_no             SMALLINT    NOT NULL,
  accommodation_hold_id  BIGINT      NULL,              -- NULL for no-accommodation bookings
  provider               VARCHAR(16) NOT NULL DEFAULT 'RAZORPAY',
  provider_order_id      VARCHAR(64) NULL,              -- set after Razorpay order creation succeeds
  receipt                VARCHAR(40) NOT NULL,          -- opaque (no personal data), e.g. FC27-7K4M9P-1
  amount_paise           BIGINT      NOT NULL,          -- = booking payable at order creation
  currency               CHAR(3)     NOT NULL DEFAULT 'INR',
  status                 VARCHAR(24) NOT NULL DEFAULT 'CREATING',
  created_at             DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at             DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  version                INT         NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_order_provider_id (provider_order_id),
  UNIQUE KEY uk_order_receipt (receipt),
  UNIQUE KEY uk_order_attempt (booking_id, attempt_no),
  UNIQUE KEY uk_order_id_booking (id, booking_id),       -- target of payment_transaction composite FK
  KEY ix_order_status_time (status, created_at),         -- stale-order reconciliation
  CONSTRAINT fk_order_booking FOREIGN KEY (booking_id) REFERENCES booking (id),
  -- hold must belong to the same booking (FK is skipped when accommodation_hold_id IS NULL)
  CONSTRAINT fk_order_hold FOREIGN KEY (accommodation_hold_id, booking_id) REFERENCES accommodation_hold (id, booking_id),
  CONSTRAINT ck_order_provider CHECK (provider IN ('RAZORPAY')),
  CONSTRAINT ck_order_amount CHECK (amount_paise > 0),
  CONSTRAINT ck_order_currency CHECK (currency = 'INR'),
  CONSTRAINT ck_order_status CHECK (status IN
      ('CREATING','CREATED','ATTEMPTED','PAID','FAILED','EXPIRED','CREATION_FAILED')),
  CONSTRAINT ck_order_provider_id CHECK (status IN ('CREATING','CREATION_FAILED') OR provider_order_id IS NOT NULL)
);

CREATE TABLE payment_transaction (                    -- one per Razorpay payment id
  id                     BIGINT       NOT NULL AUTO_INCREMENT,
  payment_order_id       BIGINT       NOT NULL,
  booking_id             BIGINT       NOT NULL,         -- denormalised for queries
  provider_payment_id    VARCHAR(64)  NOT NULL,
  status                 VARCHAR(16)  NOT NULL,         -- monotonic: CAPTURED is never downgraded by a late FAILED event
  amount_paise           BIGINT       NOT NULL,
  currency               CHAR(3)      NOT NULL,
  method                 VARCHAR(32)  NULL,             -- upi/card/netbanking; no instrument details
  first_verified_via     VARCHAR(24)  NOT NULL,
  signature_verified     BOOLEAN      NOT NULL DEFAULT FALSE,
  captured_at            DATETIME(3)  NULL,
  failed_at              DATETIME(3)  NULL,
  error_code             VARCHAR(64)  NULL,
  error_description      VARCHAR(255) NULL,
  applied_at             DATETIME(3)  NULL,             -- set exactly once when applied to booking/inventory
  application_result     VARCHAR(32)  NULL,
  created_at             DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at             DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  version                INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_txn_provider_payment (provider_payment_id),   -- payment-level idempotency key (§7.7)
  UNIQUE KEY uk_txn_id_booking (id, booking_id),               -- target of refund/review composite FKs
  KEY ix_txn_order (payment_order_id, booking_id),
  KEY ix_txn_booking (booking_id),
  KEY ix_txn_status (status, created_at),
  -- booking_id must be the order's booking
  CONSTRAINT fk_txn_order FOREIGN KEY (payment_order_id, booking_id) REFERENCES payment_order (id, booking_id),
  CONSTRAINT fk_txn_booking FOREIGN KEY (booking_id) REFERENCES booking (id),
  CONSTRAINT ck_txn_status CHECK (status IN ('CREATED','AUTHORIZED','CAPTURED','FAILED')),
  CONSTRAINT ck_txn_amount CHECK (amount_paise >= 0),
  CONSTRAINT ck_txn_verified_via CHECK (first_verified_via IN
      ('CHECKOUT_CALLBACK','WEBHOOK','RECONCILIATION','ADMIN_RECONCILE')),
  CONSTRAINT ck_txn_application CHECK (application_result IS NULL OR application_result IN
      ('CONFIRMED','CONFIRMED_LATE_RERESERVED','PAYMENT_REVIEW','DUPLICATE_PAYMENT','AMOUNT_MISMATCH',
       'CANCELLED_BOOKING')),
  CONSTRAINT ck_txn_applied CHECK ((applied_at IS NULL) = (application_result IS NULL))
);

CREATE TABLE payment_webhook_event (
  id                     BIGINT       NOT NULL AUTO_INCREMENT,
  provider_event_id      VARCHAR(64)  NULL,             -- X-Razorpay-Event-Id header: event-level identity
  signature_valid        BOOLEAN      NOT NULL,
  payload_sha256         CHAR(64)     NOT NULL,         -- diagnostics only; NOT an identity (§7.7)
  -- Only VALID events participate in de-duplication, so a forged request carrying a real
  -- event id can never block the genuine event.
  dedupe_event_id        VARCHAR(64) GENERATED ALWAYS AS (CASE WHEN signature_valid THEN provider_event_id END) STORED,
  event_type             VARCHAR(64)  NULL,
  provider_order_id      VARCHAR(64)  NULL,
  provider_payment_id    VARCHAR(64)  NULL,
  payload                JSON         NULL,             -- stored only when signature is valid; retention per policy
  processing_status      VARCHAR(16)  NOT NULL,
  attempts               SMALLINT     NOT NULL DEFAULT 0,
  last_error             VARCHAR(500) NULL,
  received_at            DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  processed_at           DATETIME(3)  NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_webhook_event_id (dedupe_event_id),
  KEY ix_webhook_payload (payload_sha256),               -- non-unique: diagnostics / support lookups
  KEY ix_webhook_status_time (processing_status, received_at),
  KEY ix_webhook_payment (provider_payment_id),
  KEY ix_webhook_order (provider_order_id),
  CONSTRAINT ck_webhook_status CHECK (processing_status IN ('RECEIVED','PROCESSED','IGNORED','FAILED','REJECTED')),
  CONSTRAINT ck_webhook_rejected CHECK (signature_valid OR (processing_status = 'REJECTED' AND payload IS NULL))
);

CREATE TABLE payment_reconciliation_log (
  id                    BIGINT       NOT NULL AUTO_INCREMENT,
  payment_order_id      BIGINT       NOT NULL,
  triggered_by          VARCHAR(16)  NOT NULL,
  admin_user_id         BIGINT       NULL,
  checked_at            DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  provider_status       VARCHAR(32)  NULL,
  local_status_before   VARCHAR(24)  NOT NULL,
  local_status_after    VARCHAR(24)  NOT NULL,
  outcome               VARCHAR(24)  NOT NULL,
  note                  VARCHAR(500) NULL,
  PRIMARY KEY (id),
  KEY ix_recon_order_time (payment_order_id, checked_at),
  KEY ix_recon_outcome_time (outcome, checked_at),
  CONSTRAINT fk_recon_order FOREIGN KEY (payment_order_id) REFERENCES payment_order (id),
  CONSTRAINT fk_recon_admin FOREIGN KEY (admin_user_id) REFERENCES admin_user (id),
  CONSTRAINT ck_recon_trigger CHECK (triggered_by IN ('SCHEDULER','ADMIN')),
  CONSTRAINT ck_recon_outcome CHECK (outcome IN ('NO_CHANGE','UPDATED','EXCEPTION_RAISED','PROVIDER_ERROR'))
);

CREATE TABLE payment_review_case (                    -- D10 review queue + other payment exceptions
  id                      BIGINT        NOT NULL AUTO_INCREMENT,
  booking_id              BIGINT        NOT NULL,
  payment_transaction_id  BIGINT        NULL,
  reason                  VARCHAR(40)   NOT NULL,
  status                  VARCHAR(16)   NOT NULL DEFAULT 'OPEN',
  resolution              VARCHAR(40)   NULL,
  resolution_note         VARCHAR(1000) NULL,
  resolved_by             BIGINT        NULL,
  resolved_at             DATETIME(3)   NULL,
  created_at              DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  version                 INT           NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_review_txn_reason (payment_transaction_id, reason),   -- idempotent case creation
  UNIQUE KEY uk_review_id_booking (id, booking_id),                   -- target of refund composite FK
  KEY ix_review_status_time (status, created_at),
  KEY ix_review_booking (booking_id),
  KEY ix_review_txn_booking (payment_transaction_id, booking_id),
  CONSTRAINT fk_review_booking FOREIGN KEY (booking_id) REFERENCES booking (id),
  CONSTRAINT fk_review_txn FOREIGN KEY (payment_transaction_id, booking_id) REFERENCES payment_transaction (id, booking_id),
  CONSTRAINT fk_review_admin FOREIGN KEY (resolved_by) REFERENCES admin_user (id),
  -- A payment whose order is unknown has no booking; it is raised as admin_notification UNMATCHED_PAYMENT instead (§7.5).
  CONSTRAINT ck_review_reason CHECK (reason IN ('LATE_PAYMENT_NO_INVENTORY','AMOUNT_MISMATCH',
      'CURRENCY_MISMATCH','DUPLICATE_PAYMENT','CANCELLED_BOOKING_PAYMENT','RECONCILIATION_MISMATCH')),
  CONSTRAINT ck_review_status CHECK (status IN ('OPEN','RESOLVED')),
  CONSTRAINT ck_review_resolution CHECK (resolution IS NULL OR resolution IN ('ACCOMMODATION_PROVIDED',
      'ALTERNATIVE_ACCEPTED','CONFIRMED_WITHOUT_ACCOMMODATION','BOOKING_REINSTATED','REFUND_RECORDED',
      'NO_ACTION_REQUIRED')),
  CONSTRAINT ck_review_resolved CHECK ((status = 'RESOLVED') =
      (resolution IS NOT NULL AND resolved_at IS NOT NULL AND resolved_by IS NOT NULL))
);
```

### V8 — Manual room allocation

```sql
CREATE TABLE room_allocation (                        -- per participant per night; full history kept
  id                         BIGINT       NOT NULL AUTO_INCREMENT,
  accommodation_night_id     BIGINT       NOT NULL,   -- the paid entitlement being fulfilled
  participant_id             BIGINT       NOT NULL,   -- copied from the entitlement; composite FK below
  night_date                 DATE         NOT NULL,   -- copied from the entitlement; composite FK below
  accommodation_type         VARCHAR(8)   NOT NULL,   -- copied from the entitlement; composite FK below
  pool_code                  VARCHAR(16)  NOT NULL,   -- copied from the entitlement; must equal room.gender_policy (A5, §7.8)
  room_id                    BIGINT       NOT NULL,
  status                     VARCHAR(16)  NOT NULL DEFAULT 'ACTIVE',
  active_accommodation_night_id BIGINT GENERATED ALWAYS AS
      (CASE WHEN status = 'ACTIVE' THEN accommodation_night_id END) STORED,
  assigned_by                BIGINT       NOT NULL,
  assigned_at                DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  assignment_note            VARCHAR(500) NULL,
  released_by                BIGINT       NULL,
  released_at                DATETIME(3)  NULL,
  release_reason             VARCHAR(500) NULL,
  replaced_by_allocation_id  BIGINT       NULL,       -- reassignment chain
  version                    INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_allocation_one_active (active_accommodation_night_id),   -- one active room per participant-night
  KEY ix_allocation_room_night (room_id, night_date, status, accommodation_type),
  KEY ix_allocation_night_status (night_date, status),
  KEY ix_allocation_participant (participant_id),
  KEY ix_allocation_entitlement (accommodation_night_id, participant_id, night_date, accommodation_type, pool_code),
  -- One composite FK ties participant, night, type and pool to the entitlement row, whose identity is immutable.
  -- (Replaces v0.2's three independent FKs, which allowed e.g. a MAT allocation for a BED entitlement.)
  CONSTRAINT fk_allocation_entitlement FOREIGN KEY
      (accommodation_night_id, participant_id, night_date, accommodation_type, pool_code)
      REFERENCES participant_accommodation_night (id, participant_id, night_date, accommodation_type, pool_code),
  CONSTRAINT fk_allocation_room FOREIGN KEY (room_id) REFERENCES room (id),
  CONSTRAINT fk_allocation_assigned_by FOREIGN KEY (assigned_by) REFERENCES admin_user (id),
  CONSTRAINT fk_allocation_released_by FOREIGN KEY (released_by) REFERENCES admin_user (id),
  CONSTRAINT fk_allocation_replaced_by FOREIGN KEY (replaced_by_allocation_id) REFERENCES room_allocation (id),
  CONSTRAINT ck_allocation_type CHECK (accommodation_type IN ('BED','MAT')),
  CONSTRAINT ck_allocation_combo CHECK ((accommodation_type = 'BED' AND pool_code = 'FAMILY')
                                     OR (accommodation_type = 'MAT' AND pool_code IN ('MALE','FEMALE'))),
  CONSTRAINT ck_allocation_status CHECK (status IN ('ACTIVE','RELEASED')),
  CONSTRAINT ck_allocation_release CHECK ((status = 'RELEASED') = (released_at IS NOT NULL AND released_by IS NOT NULL))
);
```

### V9 — Refunds and manual collections

```sql
CREATE TABLE refund_record (                          -- refunds are executed outside the app and recorded here
  id                       BIGINT        NOT NULL AUTO_INCREMENT,
  booking_id               BIGINT        NOT NULL,
  payment_transaction_id   BIGINT        NULL,        -- original Razorpay payment, when applicable
  booking_modification_id  BIGINT        NULL,        -- D9 difference being settled
  payment_review_case_id   BIGINT        NULL,        -- D10 resolution
  amount_paise             BIGINT        NOT NULL,
  currency                 CHAR(3)       NOT NULL DEFAULT 'INR',
  refund_method            VARCHAR(24)   NOT NULL,
  external_reference       VARCHAR(100)  NULL,
  status                   VARCHAR(16)   NOT NULL DEFAULT 'PENDING',
  reason                   VARCHAR(1000) NOT NULL,
  processed_at             DATETIME(3)   NULL,
  recorded_by              BIGINT        NOT NULL,
  idempotency_key          VARCHAR(64)   NULL,
  created_at               DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at               DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  version                  INT           NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_refund_idempotency (idempotency_key),
  KEY ix_refund_booking (booking_id),
  KEY ix_refund_txn (payment_transaction_id, booking_id),
  KEY ix_refund_modification (booking_modification_id, booking_id),
  KEY ix_refund_review (payment_review_case_id, booking_id),
  KEY ix_refund_status (status, created_at),
  CONSTRAINT fk_refund_booking FOREIGN KEY (booking_id) REFERENCES booking (id),
  -- every linked row must belong to the same booking (each FK is skipped when its link column is NULL)
  CONSTRAINT fk_refund_txn FOREIGN KEY (payment_transaction_id, booking_id) REFERENCES payment_transaction (id, booking_id),
  CONSTRAINT fk_refund_modification FOREIGN KEY (booking_modification_id, booking_id)
      REFERENCES booking_modification (id, booking_id),
  CONSTRAINT fk_refund_review FOREIGN KEY (payment_review_case_id, booking_id) REFERENCES payment_review_case (id, booking_id),
  CONSTRAINT fk_refund_admin FOREIGN KEY (recorded_by) REFERENCES admin_user (id),
  CONSTRAINT ck_refund_amount CHECK (amount_paise > 0),
  CONSTRAINT ck_refund_currency CHECK (currency = 'INR'),
  CONSTRAINT ck_refund_method CHECK (refund_method IN ('RAZORPAY_DASHBOARD','BANK_TRANSFER','UPI','CASH','OTHER')),
  CONSTRAINT ck_refund_status CHECK (status IN ('PENDING','PROCESSED','FAILED','CANCELLED')),
  CONSTRAINT ck_refund_processed CHECK (status <> 'PROCESSED' OR processed_at IS NOT NULL)
);

CREATE TABLE manual_collection (                      -- D9 extra amounts collected outside Razorpay checkout (A12)
  id                       BIGINT        NOT NULL AUTO_INCREMENT,
  booking_id               BIGINT        NOT NULL,
  booking_modification_id  BIGINT        NULL,
  amount_paise             BIGINT        NOT NULL,
  currency                 CHAR(3)       NOT NULL DEFAULT 'INR',
  collection_method        VARCHAR(24)   NOT NULL,
  external_reference       VARCHAR(100)  NULL,
  received_at              DATETIME(3)   NOT NULL,
  note                     VARCHAR(500)  NULL,
  recorded_by              BIGINT        NOT NULL,
  idempotency_key          VARCHAR(64)   NULL,
  created_at               DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_collection_idempotency (idempotency_key),
  KEY ix_collection_booking (booking_id),
  KEY ix_collection_modification (booking_modification_id, booking_id),
  CONSTRAINT fk_collection_booking FOREIGN KEY (booking_id) REFERENCES booking (id),
  CONSTRAINT fk_collection_modification FOREIGN KEY (booking_modification_id, booking_id)
      REFERENCES booking_modification (id, booking_id),
  CONSTRAINT fk_collection_admin FOREIGN KEY (recorded_by) REFERENCES admin_user (id),
  CONSTRAINT ck_collection_amount CHECK (amount_paise > 0),
  CONSTRAINT ck_collection_currency CHECK (currency = 'INR'),
  CONSTRAINT ck_collection_method CHECK (collection_method IN
      ('CASH','UPI','BANK_TRANSFER','RAZORPAY_PAYMENT_LINK','OTHER'))
);
```

### V10 — Email outbox

```sql
CREATE TABLE email_outbox (                           -- written in the same transaction as the business change
  id                   BIGINT       NOT NULL AUTO_INCREMENT,
  booking_id           BIGINT       NULL,
  template_code        VARCHAR(32)  NOT NULL,          -- English templates only (D7/D13)
  recipient_email      VARCHAR(254) NOT NULL,
  dedupe_key           VARCHAR(150) NOT NULL,          -- e.g. PAYMENT_RECEIPT:txn:123 — duplicate webhooks cannot double-send
  status               VARCHAR(16)  NOT NULL DEFAULT 'PENDING',
  attempt_count        SMALLINT     NOT NULL DEFAULT 0,
  max_attempts         SMALLINT     NOT NULL DEFAULT 6,
  next_attempt_at      DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  locked_until         DATETIME(3)  NULL,
  last_error           VARCHAR(500) NULL,
  provider_message_id  VARCHAR(128) NULL,
  created_at           DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  sent_at              DATETIME(3)  NULL,
  PRIMARY KEY (id),
  UNIQUE KEY uk_outbox_dedupe (dedupe_key),
  KEY ix_outbox_due (status, next_attempt_at),
  KEY ix_outbox_booking (booking_id),
  CONSTRAINT fk_outbox_booking FOREIGN KEY (booking_id) REFERENCES booking (id),
  CONSTRAINT ck_outbox_template CHECK (template_code IN ('BOOKING_CONFIRMATION','PAYMENT_RECEIPT',
      'ROOM_ALLOCATION','BOOKING_MODIFIED','BOOKING_CANCELLED','REFUND_RECORDED')),
  CONSTRAINT ck_outbox_status CHECK (status IN ('PENDING','SENDING','SENT','FAILED','DEAD')),
  CONSTRAINT ck_outbox_attempts CHECK (attempt_count >= 0 AND attempt_count <= max_attempts),
  CONSTRAINT ck_outbox_sent CHECK ((status = 'SENT') = (sent_at IS NOT NULL))
);
```

### V11 — Seed reference data

```sql
INSERT INTO camp_date  (camp_date, sort_order)  VALUES ('2027-01-15',1), ('2027-01-16',2), ('2027-01-17',3);
INSERT INTO camp_night (night_date, sort_order) VALUES ('2027-01-15',1), ('2027-01-16',2);

-- D1/D2 defaults (stored as UTC): opens 26 Dec 2026 00:00 IST; closes after 15 Jan 2027 23:59 IST (A7)
INSERT INTO camp_settings (id, event_name, registration_opens_at, registration_closes_at, registration_mode)
VALUES (1, 'Family Camp 2027', '2026-12-25 18:30:00.000', '2027-01-15 18:30:00.000', 'SCHEDULED');

-- Six pools, total 0 until rooms are configured
INSERT INTO inventory_pool (night_date, accommodation_type, pool_code) VALUES
  ('2027-01-15','MAT','MALE'), ('2027-01-15','MAT','FEMALE'), ('2027-01-15','BED','FAMILY'),
  ('2027-01-16','MAT','MALE'), ('2027-01-16','MAT','FEMALE'), ('2027-01-16','BED','FAMILY');

-- Approved initial prices as an editable DRAFT; admin reviews and locks before go-live
INSERT INTO pricing_version (version_label, status, child_max_age,
  adult_registration_fee_paise, child_registration_fee_paise,
  bed_gross_per_night_paise, bed_subsidy_per_night_paise, mat_gross_per_night_paise, mat_subsidy_per_night_paise)
VALUES ('2027-v1', 'DRAFT', 12, 20000, 10000, 30000, 15000, 10000, 10000);
```

### V12 — Duplicate dismissal

See `V12__duplicate_dismissal.sql` (approved decision 9).

### V13 — Voluntary full payment and gift offering (approved 26 Dec 2026)

This migration adds columns with safe defaults and replaces the payable CHECKs. It does not rewrite data: existing rows read as "subsidised, no gift" and still satisfy the new constraints. `v_booking_financials` (repeatable) expects only the gift from a cancelled booking, never chases a cancelled booking for money, and exposes `gift_paise`. `v_subsidy_summary` adds `subsidy_waived_paise`.

```sql
-- V13: voluntary full accommodation payment (subsidy waiver) and voluntary gift offering (approved 26 Dec 2026).
--
-- * subsidy_opt_out: the booking contact chose to pay the full (gross) accommodation amount. One choice per booking,
--   applied to every participant with accommodation. When set, the applied subsidy is 0 and the subsidy that would
--   have applied is kept in *_subsidy_waived_paise, so reports can show how much was waived.
-- * gift_paise: voluntary gift towards camp expenses, per booking, added to the payable total. Never part of a
--   participant charge and never refunded on cancellation (approved).
--
-- Additive only: new columns default to 0 / not opted out, so every existing booking, snapshot, charge and line keeps
-- its amounts (subsidised, no gift). Existing CHECKs are replaced by equivalents that include the gift; for existing
-- rows the gift is 0, so the new rules hold for them unchanged.

ALTER TABLE booking
  ADD COLUMN subsidy_opt_out                     TINYINT(1) NOT NULL DEFAULT 0 AFTER accommodation_subsidy_paise,
  ADD COLUMN accommodation_subsidy_waived_paise  BIGINT     NOT NULL DEFAULT 0 AFTER subsidy_opt_out,
  ADD COLUMN gift_paise                          BIGINT     NOT NULL DEFAULT 0 AFTER accommodation_subsidy_waived_paise;

ALTER TABLE booking
  DROP CHECK ck_booking_payable,
  ADD CONSTRAINT ck_booking_payable CHECK (payable_total_paise =
      registration_total_paise + accommodation_gross_paise - accommodation_subsidy_paise + gift_paise),
  ADD CONSTRAINT ck_booking_gift CHECK (gift_paise >= 0),
  ADD CONSTRAINT ck_booking_waiver CHECK (accommodation_subsidy_waived_paise >= 0
      AND accommodation_subsidy_waived_paise <= accommodation_gross_paise
      AND (subsidy_opt_out = 1 OR accommodation_subsidy_waived_paise = 0)
      AND (subsidy_opt_out = 0 OR accommodation_subsidy_paise = 0));

ALTER TABLE booking_price_snapshot
  ADD COLUMN subsidy_opt_out                     TINYINT(1) NOT NULL DEFAULT 0 AFTER accommodation_subsidy_paise,
  ADD COLUMN accommodation_subsidy_waived_paise  BIGINT     NOT NULL DEFAULT 0 AFTER subsidy_opt_out,
  ADD COLUMN gift_paise                          BIGINT     NOT NULL DEFAULT 0 AFTER accommodation_subsidy_waived_paise;

ALTER TABLE booking_price_snapshot
  DROP CHECK ck_snapshot_payable,
  ADD CONSTRAINT ck_snapshot_payable CHECK (payable_total_paise =
      registration_total_paise + accommodation_gross_paise - accommodation_subsidy_paise + gift_paise),
  ADD CONSTRAINT ck_snapshot_gift CHECK (gift_paise >= 0),
  ADD CONSTRAINT ck_snapshot_waiver CHECK (accommodation_subsidy_waived_paise >= 0
      AND accommodation_subsidy_waived_paise <= accommodation_gross_paise
      AND (subsidy_opt_out = 1 OR accommodation_subsidy_waived_paise = 0)
      AND (subsidy_opt_out = 0 OR accommodation_subsidy_paise = 0));

-- Per participant and per night: net = gross - subsidy is unchanged; the waived subsidy is recorded beside it.
ALTER TABLE participant_charge
  ADD COLUMN accommodation_subsidy_waived_paise BIGINT NOT NULL DEFAULT 0 AFTER accommodation_subsidy_paise,
  ADD CONSTRAINT ck_charge_waiver CHECK (accommodation_subsidy_waived_paise >= 0
      AND accommodation_subsidy_waived_paise <= accommodation_gross_paise
      AND (accommodation_subsidy_waived_paise = 0 OR accommodation_subsidy_paise = 0));

ALTER TABLE charge_line
  ADD COLUMN subsidy_waived_paise BIGINT NOT NULL DEFAULT 0 AFTER subsidy_paise,
  ADD CONSTRAINT ck_line_waiver CHECK (subsidy_waived_paise >= 0 AND subsidy_waived_paise <= gross_paise
      AND (subsidy_waived_paise = 0 OR subsidy_paise = 0)
      AND (line_type = 'ACCOMMODATION' OR subsidy_waived_paise = 0));
```

---

### V14 — Standalone gift offering (approved 26 Dec 2026)

This migration is additive. It creates `gift_offering`, `gift_offering_payment` and `gift_offering_refund`. It adds a nullable `email_outbox.gift_offering_id` and replaces `ck_outbox_template` with a version that also allows `GIFT_OFFERING_RECEIPT`. No existing row is changed, and nothing references `booking`.

Lock order for gift offerings: `gift_offering` → `gift_offering_payment` (ids ascending). Gift transactions never lock booking rows, and booking transactions never lock gift rows.

```sql
-- V14 — Standalone gift offerings (approved 26 Dec 2026)
-- A visitor gives towards camp expenses from the landing page without registering. These records are completely
-- separate from bookings: no booking_id anywhere, and the booking-level gift (booking.gift_paise, V13) is unrelated.
-- Additive only: three new tables, one nullable email_outbox column and a wider email template check. No existing
-- row is changed. Never edit after it has been applied anywhere; change the schema with a new migration.
-- Lock order (same transaction): gift_offering → gift_offering_payment → gift_offering_refund (ids ascending).

CREATE TABLE gift_offering (
  id                   BIGINT       NOT NULL AUTO_INCREMENT,
  receipt_number       VARCHAR(16)  NOT NULL,             -- GIFT27-XXXXXX (approved format)
  access_token         CHAR(43)     NOT NULL,             -- 256-bit random (base64url): secret of the public receipt link
  contributor_name     VARCHAR(100) NULL,                 -- all three optional (anonymous offerings allowed)
  contributor_mobile   VARCHAR(13)  NULL,                 -- +91XXXXXXXXXX (decision 28)
  contributor_email    VARCHAR(254) NULL,
  amount_paise         BIGINT       NOT NULL,             -- validated server-side; ceiling is app.gift-offering.max-paise
  currency             CHAR(3)      NOT NULL DEFAULT 'INR',
  status               VARCHAR(16)  NOT NULL DEFAULT 'CREATING',
  provider             VARCHAR(16)  NOT NULL DEFAULT 'RAZORPAY',
  provider_order_id    VARCHAR(64)  NULL,                 -- set once the Razorpay order exists
  provider_payment_id  VARCHAR(64)  NULL,                 -- the verified captured payment applied to this offering
  payment_method       VARCHAR(32)  NULL,                 -- upi/card/netbanking; no instrument details
  verified_via         VARCHAR(24)  NULL,
  paid_at              DATETIME(3)  NULL,                 -- when the backend verified the capture
  refunded_paise       BIGINT       NOT NULL DEFAULT 0,   -- sum of gift_offering_refund (kept under the offering lock)
  refund_status        VARCHAR(20)  NOT NULL DEFAULT 'NONE',
  idempotency_key      VARCHAR(64)  NOT NULL,             -- independent of booking idempotency_record
  request_hash         CHAR(64)     NOT NULL,             -- same key + different body => rejected
  created_at           DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at           DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  version              INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_gift_receipt (receipt_number),
  UNIQUE KEY uk_gift_token (access_token),
  UNIQUE KEY uk_gift_provider_order (provider_order_id),
  UNIQUE KEY uk_gift_provider_payment (provider_payment_id),
  UNIQUE KEY uk_gift_idempotency (idempotency_key),
  KEY ix_gift_status_time (status, created_at),
  KEY ix_gift_paid_at (paid_at),
  CONSTRAINT ck_gift_amount CHECK (amount_paise >= 100),  -- Razorpay minimum ₹1
  CONSTRAINT ck_gift_currency CHECK (currency = 'INR'),
  CONSTRAINT ck_gift_provider CHECK (provider IN ('RAZORPAY')),
  CONSTRAINT ck_gift_status CHECK (status IN ('CREATING','CREATION_FAILED','PENDING','PAID','FAILED','EXPIRED')),
  CONSTRAINT ck_gift_order CHECK (status IN ('CREATING','CREATION_FAILED') OR provider_order_id IS NOT NULL),
  CONSTRAINT ck_gift_paid CHECK ((status = 'PAID') = (provider_payment_id IS NOT NULL AND paid_at IS NOT NULL)),
  CONSTRAINT ck_gift_verified_via CHECK (verified_via IS NULL OR verified_via IN
      ('CHECKOUT_CALLBACK','WEBHOOK','RECONCILIATION')),
  CONSTRAINT ck_gift_refunded CHECK (refunded_paise >= 0 AND refunded_paise <= amount_paise
      AND (refunded_paise = 0 OR status = 'PAID')),
  CONSTRAINT ck_gift_refund_status CHECK (refund_status IN ('NONE','PARTIALLY_REFUNDED','REFUNDED')
      AND (refund_status = 'NONE') = (refunded_paise = 0)
      AND (refund_status = 'REFUNDED') = (refunded_paise = amount_paise))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE gift_offering_payment (                   -- one row per Razorpay payment id (transaction history)
  id                   BIGINT       NOT NULL AUTO_INCREMENT,
  gift_offering_id     BIGINT       NOT NULL,
  provider_payment_id  VARCHAR(64)  NOT NULL,
  status               VARCHAR(16)  NOT NULL,             -- monotonic: CAPTURED is never downgraded
  amount_paise         BIGINT       NOT NULL,
  currency             CHAR(3)      NOT NULL,
  method               VARCHAR(32)  NULL,
  first_verified_via   VARCHAR(24)  NOT NULL,
  signature_verified   BOOLEAN      NOT NULL DEFAULT FALSE,
  captured_at          DATETIME(3)  NULL,
  failed_at            DATETIME(3)  NULL,
  error_code           VARCHAR(64)  NULL,
  error_description    VARCHAR(255) NULL,
  application_result   VARCHAR(24)  NULL,                 -- set exactly once when a capture is applied
  applied_at           DATETIME(3)  NULL,
  created_at           DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at           DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  version              INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_gift_payment_provider (provider_payment_id),
  KEY ix_gift_payment_offering (gift_offering_id),
  CONSTRAINT fk_gift_payment_offering FOREIGN KEY (gift_offering_id) REFERENCES gift_offering (id),
  CONSTRAINT ck_gift_payment_status CHECK (status IN ('CREATED','AUTHORIZED','CAPTURED','FAILED')),
  CONSTRAINT ck_gift_payment_amount CHECK (amount_paise >= 0),
  CONSTRAINT ck_gift_payment_via CHECK (first_verified_via IN ('CHECKOUT_CALLBACK','WEBHOOK','RECONCILIATION')),
  CONSTRAINT ck_gift_payment_result CHECK (application_result IS NULL OR application_result IN
      ('APPLIED','DUPLICATE_PAYMENT','AMOUNT_MISMATCH')),
  CONSTRAINT ck_gift_payment_applied CHECK ((applied_at IS NULL) = (application_result IS NULL))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE gift_offering_refund (                    -- refunds are paid outside the app and recorded here
  id                   BIGINT        NOT NULL AUTO_INCREMENT,
  gift_offering_id     BIGINT        NOT NULL,
  amount_paise         BIGINT        NOT NULL,
  currency             CHAR(3)       NOT NULL DEFAULT 'INR',
  refund_method        VARCHAR(24)   NOT NULL,
  external_reference   VARCHAR(100)  NULL,
  reason               VARCHAR(1000) NOT NULL,
  recorded_by          BIGINT        NOT NULL,
  created_at           DATETIME(3)   NOT NULL DEFAULT CURRENT_TIMESTAMP(3),  -- recorded (= paid out) at
  PRIMARY KEY (id),
  KEY ix_gift_refund_offering (gift_offering_id),
  KEY ix_gift_refund_time (created_at),
  CONSTRAINT fk_gift_refund_offering FOREIGN KEY (gift_offering_id) REFERENCES gift_offering (id),
  CONSTRAINT fk_gift_refund_admin FOREIGN KEY (recorded_by) REFERENCES admin_user (id),
  CONSTRAINT ck_gift_refund_amount CHECK (amount_paise > 0),
  CONSTRAINT ck_gift_refund_currency CHECK (currency = 'INR'),
  CONSTRAINT ck_gift_refund_method CHECK (refund_method IN ('RAZORPAY_DASHBOARD','BANK_TRANSFER','UPI','CASH','OTHER'))
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- Receipt email for a standalone offering: reuses the outbox worker and its retry/dedupe; never tied to a booking.
ALTER TABLE email_outbox
  ADD COLUMN gift_offering_id BIGINT NULL AFTER booking_id,
  ADD KEY ix_outbox_gift_offering (gift_offering_id),
  ADD CONSTRAINT fk_outbox_gift_offering FOREIGN KEY (gift_offering_id) REFERENCES gift_offering (id),
  DROP CHECK ck_outbox_template,
  ADD CONSTRAINT ck_outbox_template CHECK (template_code IN ('BOOKING_CONFIRMATION','PAYMENT_RECEIPT',
      'ROOM_ALLOCATION','BOOKING_MODIFIED','BOOKING_CANCELLED','REFUND_RECORDED','GIFT_OFFERING_RECEIPT')),
  ADD CONSTRAINT ck_outbox_gift_offering CHECK ((template_code = 'GIFT_OFFERING_RECEIPT')
      = (gift_offering_id IS NOT NULL AND booking_id IS NULL));
```

## 6. How the schema enforces the approved rules

| Rule | Enforcement |
|---|---|
| No inventory overbooking | `ck_pool_no_overbooking` on `inventory_pool` (database-level), plus row locks (§7) |
| Bed/mat inventory separate | Separate pool rows per `accommodation_type`; `ck_pool_combo` |
| Men's and women's mats separate | Separate `MAT/MALE` and `MAT/FEMALE` pool rows per night |
| No men's/women's beds | `ck_room_beds_family_only`; `ck_pool_combo` (BED only in FAMILY pool) |
| Bed + mat ≤ physical capacity; one person = one slot | `ck_room_capacity`; one hold item / allocation row per participant-night |
| Stock configured once, applies per night (D4) | Stock on `room` only; each night has its own pool row, summing the same room stock |
| Per-night availability | Pools keyed by `night_date` |
| Attendance independent of nights | `participant_attendance → camp_date` versus `participant_accommodation_night → camp_night`; no FK or derivation between them |
| Bookings without accommodation | `participant.accommodation_type NULL`; zero night rows, zero hold items; `payment_order.accommodation_hold_id NULL` |
| One type for all nights (decision 4) | `participant.accommodation_type` single column; night rows copy it |
| One active hold per booking | `uk_hold_one_active_per_booking` on generated `active_booking_id` |
| Mixed-family beds, manual allocation, several families per room | `BED/FAMILY` pool; `room_allocation` has no per-family constraint, so any number of participants up to capacity |
| Different rooms per night (D11) | `room_allocation` keyed per `accommodation_night_id` (per night); "same room both nights" = two rows inserted in one transaction |
| One active room per participant-night | `uk_allocation_one_active` |
| Allocation matches participant, night, type and pool of its entitlement | Composite `fk_allocation_entitlement`; entitlement identity immutable (`uk_accom_night_live`); room policy/stock under room lock (§7.8) |
| Hold item counts against the entitlement's own pool | Composite `fk_hold_item_night` + `fk_hold_item_pool` |
| Hold ≠ registration (A8) | Only `CONFIRMED`/`PAYMENT_REVIEW` bookings are registrations; all views filter on that (§3.5, §9) |
| Original financial snapshot preserved (D9) | `booking_price_snapshot` revisions, insert-only; `ck_snapshot_original`; edits add revision n+1 |
| Edit difference recorded, never silently settled | `booking_modification.difference_paise` (generated) + `ck_modification_settlement_rule` |
| Duplicate webhook processing prevented | `uk_webhook_event_id` (valid events only); `uk_txn_provider_payment`; `applied_at` set once under booking lock (§7.7) |
| Duplicate emails prevented | `uk_outbox_dedupe` |
| Duplicate booking creation on retry | `uk_idempotency (scope, key)` |
| Single published price version; pricing lock | `uk_pricing_single_locked`; service rejects edits when `status='LOCKED'` (§8.4) |
| Registration window configurable (D1) | `camp_settings` singleton; times stored UTC, edited in IST; every change written to `audit_log` |
| Late payment never discarded (D10) | `payment_transaction` row always written; `application_result` records the outcome; `payment_review_case` + `admin_notification` |
| Refunds ≤ captured amount | Service check under `SELECT … FOR UPDATE` on the `payment_transaction` row (cross-row; not expressible as CHECK) |
| No participant cap (D8) | None modelled |

---

## 7. Concurrency design

### 7.1 Locking rules (apply to every transaction)

| # | Rule | Why |
|---|---|---|
| L1 | **Global lock order:** `booking` → `payment_order` → `payment_transaction` → `accommodation_hold` → `room` (id ascending) → `inventory_pool` (id ascending). A transaction may skip levels but never goes back up. Several rows of one table are locked in ascending id. | A consistent order makes lock cycles, and therefore deadlocks between these flows, impossible. |
| L2 | **The booking row is the aggregate lock.** Any change to rows owned by a booking (participants, nights, holds, payment application, allocations, modifications, refunds) starts with `SELECT … FROM booking WHERE id = ? FOR UPDATE`. | Every flow that touches the same booking serialises at one point; all later decisions are made with a stable view of that booking. |
| L3 | **Lock a parent row before inserting children that reference it.** Pools are locked before hold items are inserted, the room before an allocation, and the booking before a `payment_transaction`. | An InnoDB foreign-key check takes a *shared* lock on the referenced index record. When the FK references the parent's primary key, inserting a child and *then* asking for `FOR UPDATE` on the parent is an S→X upgrade, and two transactions doing that deadlock (reproduced in §14.3). v0.2's payment path did exactly this: it inserted `payment_transaction` (FK → `booking.id`) before locking the booking. Composite FKs that reference a secondary unique key lock that key's record instead, but the rule is applied uniformly. |
| L4 | **Locks never span transactions**, provider calls or user interaction. Scans that look for work use plain, non-locking reads; each unit of work then opens its own transaction and re-checks state under lock. | v0.2's expiry worker took `FOR UPDATE SKIP LOCKED` on holds before the booking (breaking L1) and then processed each hold "in its own transaction", which either held locks across transactions or made the initial lock useless. |
| L5 | **Conditional state transitions.** Every status change is `UPDATE … WHERE id = ? AND status = <expected>`. Counters move only when that update affects exactly one row. | Exactly-once effects even if two processes reach the same decision. |
| L6 | **Database backstops:** `ck_pool_nonneg` (no negative counter) and `ck_pool_no_overbooking` (no oversell). | A bug becomes an error, never a wrong count. |
| L7 | **Deadlock or lock-wait timeout** (should not occur under L1–L3): public requests retry once; workers retry on the next sweep. | Defence in depth. |

Lock sequence per flow (each is a subsequence of L1):

| Flow | Locks, in order |
|---|---|
| Checkout, new booking | inserts a new booking (invisible to others) → `inventory_pool` (asc) |
| Checkout retry, existing unpaid booking | `booking` → `accommodation_hold` → `inventory_pool` (asc) |
| Hold expiry (`expireHold`) | `booking` (`SKIP LOCKED`) → `accommodation_hold` → `inventory_pool` (asc) |
| Order-creation result / failure | `booking` → `payment_order` (→ `accommodation_hold` → `inventory_pool` on failure) |
| Payment application | `booking` → `payment_order` → `payment_transaction` → `accommodation_hold` → `inventory_pool` (asc) |
| Room allocation / reassignment / release | `booking` → `room` (asc) → `inventory_pool` (asc) |
| Room stock, policy or active change (D12) | `room` → `inventory_pool` (asc) |
| Admin booking edit (D9) | `booking` → `room` (if allocated) → `inventory_pool` (asc) |
| Refund / manual collection record | `booking` → `payment_transaction` |
| Pricing lock, settings change | that row only |

### 7.2 Shared routine `expireHold(holdId)`

Used by the expiry worker and by the checkout pre-step. Short, one transaction per hold:

```sql
-- outside any transaction (plain read; booking_id never changes)
SELECT booking_id FROM accommodation_hold WHERE id = :hold;

START TRANSACTION;
SELECT id FROM booking WHERE id = :booking FOR UPDATE SKIP LOCKED;
  -- no row returned => booking busy (e.g. a payment is being applied): ROLLBACK, retry on next sweep
SELECT status, expires_at FROM accommodation_hold WHERE id = :hold FOR UPDATE;
  -- status <> 'ACTIVE' (already CONVERTED/EXPIRED/RELEASED) or expires_at >= :now  =>  COMMIT, nothing to do
SELECT inventory_pool_id, COUNT(*) AS n FROM accommodation_hold_item WHERE hold_id = :hold GROUP BY inventory_pool_id;
SELECT id FROM inventory_pool WHERE id IN (:pools) ORDER BY id FOR UPDATE;
UPDATE accommodation_hold SET status = 'EXPIRED', closed_at = :now, close_reason = 'TIMEOUT'
 WHERE id = :hold AND status = 'ACTIVE';                         -- must affect exactly 1 row, else ROLLBACK
UPDATE inventory_pool SET held_quantity = held_quantity - :n WHERE id = :pool;   -- per pool, ascending id
COMMIT;
```

Night rows are not touched; they stay `PENDING` and count nothing (A8).

### 7.3 Hold expiry worker

Every 15 seconds:

```sql
SELECT id FROM accommodation_hold
 WHERE status = 'ACTIVE' AND expires_at < :now
 ORDER BY expires_at LIMIT 100;          -- plain read via ix_hold_status_expiry; takes no locks
```

It then calls `expireHold(id)` for each row. Several worker instances may run: the booking lock plus L5 make each release happen exactly once, and `SKIP LOCKED` means a worker never waits behind a payment that is in progress.

### 7.4 Checkout

**Pre-step (no transaction of its own):** find lapsed holds that block the requested pools and release them first, so stock freed by abandoned checkouts is visible immediately:

```sql
SELECT DISTINCT h.id FROM accommodation_hold h JOIN accommodation_hold_item i ON i.hold_id = h.id
 WHERE h.status = 'ACTIVE' AND h.expires_at < :now AND i.inventory_pool_id IN (:requested_pools);
```

It then calls `expireHold` for each hold found.

**New booking, one transaction:**

1. Check that registration is open (§8.1). Check the idempotency key: the unique `(scope, key)` makes a concurrent duplicate request wait, then fail with a duplicate error that returns the stored result.
2. Insert the booking, participants, attendance, night rows (`PENDING`), price snapshot revision 1 with its charges, and the idempotency record.
3. No accommodation requested: insert `payment_order` (`CREATING`), then commit. No pool is touched.
4. Otherwise insert `accommodation_hold` (`ACTIVE`, `expires_at = now + 5 min`).
5. `SELECT … FROM inventory_pool WHERE id IN (:needed) ORDER BY id FOR UPDATE`.
6. For every pool, check `available_quantity >= needed`. If not, roll back and return `INVENTORY_UNAVAILABLE` naming the night and type. The user may remove accommodation and register without it (D8).
7. `UPDATE inventory_pool SET held_quantity = held_quantity + :n` for each pool, in ascending id.
8. Insert the hold items (pools already X-locked, L3) and `payment_order` (`CREATING`). Commit.

**After commit:** call Razorpay to create the order, outside any transaction. On success, a short transaction locks the booking and sets `provider_order_id` and `CREATED`. On failure it sets `CREATION_FAILED` and releases the hold at once (`RELEASED` / `ORDER_CREATION_FAILED`, `held −n`, same lock order).

**Retry of an unpaid booking** (A8; registration must be open, see B1), one transaction:

1. Lock the booking; it must be `PENDING_PAYMENT`.
2. Lock its `ACTIVE` hold, if any.
   - Not yet expired: **reuse** it and its latest open order. No new reservation is made.
   - Expired: expire it inline (same steps as `expireHold`, same lock order).
3. Create a new hold and a new `payment_order` (`attempt_no + 1`) exactly as in steps 4–8 above.

An earlier Razorpay order of the same booking may still be paid in another tab. The design does not depend on cancelling it; §7.5 handles that payment safely.

### 7.5 Payment application (one routine for callback, webhook, reconciliation and admin reconcile)

**Evidence first, outside any transaction:**
- **Callback:** verify the checkout signature (HMAC of `order_id|payment_id` with the key secret), then fetch the payment from the Razorpay API.
- **Webhook:** the signed payload.
- **Reconciliation:** the Razorpay API.

A booking is confirmed only on a **captured** payment whose amount, currency and order match (doc 09). The browser is never trusted.

**Order lookup** (plain read): `payment_order` by `provider_order_id` gives `booking_id`. An unknown order has no booking, so nothing changes: the event is recorded and an `admin_notification` of type `UNMATCHED_PAYMENT` (CRITICAL, deduplicated by payment id) is raised. Money is never silently dropped.

**One transaction:**

1. `SELECT … FROM booking WHERE id = ? FOR UPDATE`, then lock the `payment_order`.
2. `SELECT … FROM payment_transaction WHERE provider_payment_id = ? FOR UPDATE`. If absent, insert it (booking already locked, L3).
   - The status only moves forward: `CREATED → AUTHORIZED → CAPTURED`.
   - `FAILED` is accepted only from `CREATED` or `AUTHORIZED`. A late `payment.failed` never downgrades `CAPTURED`.
3. If `applied_at IS NOT NULL`, commit and return the recorded `application_result` (idempotent).
4. If the status is not `CAPTURED`, update the status, commit and stop.
   - `AUTHORIZED`: wait for capture.
   - `FAILED`: the booking's `payment_status` becomes `FAILED`, it stays `PENDING_PAYMENT`, and a retry is possible.
5. Decide, using the locked booking:

| Booking state | Action | `application_result` |
|---|---|---|
| Amount or currency ≠ order | Review case `AMOUNT_MISMATCH` / `CURRENCY_MISMATCH` + notification; booking and inventory untouched | `AMOUNT_MISMATCH` |
| `CONFIRMED` or `PAYMENT_REVIEW` (another payment already applied) | Review case `DUPLICATE_PAYMENT` + notification; inventory untouched | `DUPLICATE_PAYMENT` |
| `CANCELLED` | Review case `CANCELLED_BOOKING_PAYMENT` + notification. Never auto-reinstated, never discarded (see B4) | `CANCELLED_BOOKING` |
| `PENDING_PAYMENT`, booking has an `ACTIVE` hold (any attempt's, even if past `expires_at`) | Lock its pools (asc). `UPDATE hold … status='CONVERTED' WHERE status='ACTIVE'` (1 row); `held −n`, `paid_unallocated +n`; the hold's nights `PENDING → CONFIRMED`; booking `CONFIRMED` | `CONFIRMED` |
| `PENDING_PAYMENT`, no active hold, live `PENDING` nights | Lock the needed pools (asc). If **every** pool has `available ≥ needed` (A9b): `paid_unallocated +n`, nights and booking `CONFIRMED`. Otherwise nights and booking become `PAYMENT_REVIEW`, plus a review case `LATE_PAYMENT_NO_INVENTORY` and a notification `LATE_PAYMENT_REVIEW`; nothing is counted | `CONFIRMED_LATE_RERESERVED` / `PAYMENT_REVIEW` |
| `PENDING_PAYMENT`, no accommodation | Booking `CONFIRMED`; no pool is touched (D8) | `CONFIRMED` |

If the booking was confirmed **after registration closed** (§8.1 evaluated at verification time), also insert a `PAYMENT_AFTER_REGISTRATION_CLOSE` notification (INFO) (A9).

6. Set booking `payment_status = 'PAID'` and `confirmed_at`, `payment_order.status = 'PAID'`, `applied_at` and `application_result`, insert outbox rows (deduplicated), then commit.

**Converting an `ACTIVE` hold whose `expires_at` has just passed** gives exactly the D10 result. Its units never left the pool, so "release, then re-reserve if available", done under the same pool locks, would always succeed. Converting directly is the same outcome without a release/re-take window. Converting the booking's **single active hold, whichever attempt created it**, is what prevents double reservation when an older order is paid.

### 7.6 Hold expiry versus payment: race analysis

Both flows lock the booking first, so for one booking they run strictly one after the other.

| Interleaving | What happens |
|---|---|
| Expiry commits first | Hold `EXPIRED`, `held −n` once. Payment then sees no active hold and takes the late path: fresh reservation from `available` (all-or-nothing) or `PAYMENT_REVIEW`. |
| Payment commits first | Hold `CONVERTED`, `held −n` / `paid_unallocated +n`. The worker either skipped the busy booking (`SKIP LOCKED`) or, when it gets the lock, sees `status <> 'ACTIVE'` and does nothing. |
| Both at the same instant | One gets the booking lock; the worker never waits (`SKIP LOCKED`), the payment waits a few milliseconds. The second actor always re-reads the hold under lock. |

| Hazard | Prevented by |
|---|---|
| Double release | Only the transaction whose `UPDATE … WHERE status = 'ACTIVE'` affects one row moves `held`; `ck_pool_nonneg` is the backstop. |
| Double reservation | At most one `ACTIVE` hold per booking (`uk_hold_one_active_per_booking`). A retry reuses or closes the old hold before creating a new one. Payment converts that single hold, or re-reserves only when none exists. A second payment is `DUPLICATE_PAYMENT` with no inventory effect. `applied_at` is set once. |
| Negative counters | L5 + `ck_pool_nonneg`. |
| Overbooking | Pools are locked `FOR UPDATE` before every availability check; `ck_pool_no_overbooking`. |
| Deadlock | L1 (single order), L3 (no S→X upgrades on FK parents), L4 (no cross-transaction locks). Verified in §13. |
| Callback and webhook together | Both wait on the booking lock; the second sees `applied_at` and returns the recorded result. |
| Two buyers, last unit | The second blocks on the pool lock, re-reads after the first commits and sees `available = 0`. |

### 7.7 Webhook and payment idempotency

Three layers. Only layers 2 and 3 are relied on for correctness.

| Layer | Key | Purpose |
|---|---|---|
| 1. Event | `provider_event_id` (`X-Razorpay-Event-Id` header), unique among **valid** events (`uk_webhook_event_id`) | Detects redelivery of the same event; audit trail |
| 2. Payment | `provider_payment_id` (`uk_txn_provider_payment`) | One transaction row per payment, however many sources report it |
| 3. Application | `payment_transaction.applied_at`, set once under the booking lock | Booking and inventory change exactly once |

**Payload hash.** v0.2 also put a UNIQUE key on `payload_sha256`. That key is removed and replaced by a non-unique index.
- It is **not** a documented event identity.
- A redelivery is not guaranteed to be byte-identical, so it does not reliably detect duplicates.
- In the unlikely case of two distinct genuine events with identical bytes, it would silently drop a real event.
- It adds no protection beyond layers 1–3. The hash is kept for diagnostics.

**Webhook endpoint:**
1. Verify the signature over the raw body.
2. Short transaction W1 inserts the event row.
3. The §7.5 routine applies the event.
4. W3 marks the event `PROCESSED`, `IGNORED` or `FAILED`.

The endpoint acknowledges with 2xx only after W1 has committed (doc 08: persist before acknowledging). `FAILED` events are retried by the reconciliation job, and after repeated failure a `WEBHOOK_FAILURE` notification is raised.

| Scenario | Handling |
|---|---|
| Duplicate delivery | W1 hits `uk_webhook_event_id`, so the existing row is loaded. `PROCESSED` / `IGNORED`: respond 2xx, no-op. `RECEIVED` / `FAILED`: process again, which is safe because of layers 2–3. |
| Checkout callback before webhook | The callback applies the payment (`first_verified_via = CHECKOUT_CALLBACK`). The webhook later finds `applied_at` set; the event is `PROCESSED` with no change. |
| Webhook before callback | The webhook applies it. The callback finds `applied_at` and returns the recorded result to the browser. |
| Reconciliation finds a captured payment | Every 5 minutes, for orders `CREATED` / `ATTEMPTED` older than ~15 minutes, the job fetches the order's payments from Razorpay. Each captured payment goes through the same routine (`RECONCILIATION`). One `payment_reconciliation_log` row is written per check. |
| Invalid signature | Row stored with `signature_valid = FALSE`, `REJECTED` and `payload NULL`. It is excluded from de-duplication, so it can never block the genuine event. A `security_event` (`WEBHOOK_SIGNATURE_INVALID`) is recorded, the response is HTTP 400, and nothing changes. |
| Different event types, same payment | `payment.authorized` → transaction `AUTHORIZED`, no confirmation. `payment.captured` and `order.paid` → same `provider_payment_id`, so one row, applied once. `payment.failed` after capture → ignored by the monotonic rule (kept on the event row). `refund.*` → `IGNORED` (refunds are recorded manually in V1). |
| Payment for an unknown order | `UNMATCHED_PAYMENT` notification (§7.5). |

### 7.8 Room allocation integrity

| Must always match | Enforced by |
|---|---|
| Allocation ↔ entitlement: participant, night, type, pool | **DB:** composite `fk_allocation_entitlement` |
| Entitlement identity never changes | **DB:** `uk_accom_night_live` (one live row per participant-night). **Service/JPA:** identity columns `updatable = false`; a change means cancel + new row |
| Hold item ↔ entitlement ↔ pool | **DB:** composite `fk_hold_item_night` + `fk_hold_item_pool` |
| Payment rows, refunds, collections ↔ same booking | **DB:** composite FKs on `(…_id, booking_id)` |
| Live entitlement ↔ participant's current type and dormitory | **Service** under the booking lock; detected by `v_integrity_exceptions` (§9) |
| Entitlement is `CONFIRMED` when allocated; allocation released before its entitlement is cancelled | **Service** under the booking lock; `v_integrity_exceptions` |
| `room.gender_policy = pool_code` (A5); room active; type has stock | **Service** under the room lock; `v_integrity_exceptions`. Not a FK, because released allocation history would then block a legitimate policy change on a room that has none active |
| Per night: active allocations of a type ≤ room stock of that type, and total ≤ physical capacity | **Service:** count after `SELECT room … FOR UPDATE` |
| One active room per participant-night | **DB:** `uk_allocation_one_active` |
| Pool counters = detail rows | `v_inventory_reconciliation` (§9), checked every 15 minutes |

**Allocation transaction:**
1. Lock the booking, then the room(s) in ascending id, then the pool.
2. Re-read the entitlement: it must be live and `CONFIRMED`, with no active allocation, unless this is a reassignment.
3. Validate the policy, active flag, type stock and capacity counts.
4. Insert the allocation.
5. `paid_unallocated −1`, `allocated +1`, then write the audit row.

"Same room both nights" = both nights in this one transaction (all-or-nothing). Reassignment = release and insert in one transaction, with no counter change if the pool is unchanged.

**Concurrent admin actions:**

| Concurrent actions | Result |
|---|---|
| Two admins allocate the same participant-night | Serialised on the booking. The second sees the active allocation and gets a conflict; `uk_allocation_one_active` is the backstop. |
| Two admins fill the last slot of one room with different people | Serialised on the room. The second recounts and finds it full. |
| Room stock reduced while someone allocates into it | Both lock the room; the second sees the other's committed result. |
| Booking edited (night cancelled or type changed) while it is being allocated | Both lock the booking; allocation re-validates that the entitlement is still live and `CONFIRMED`. |
| Room policy or active flag changed while it is being allocated | Room lock; the change is refused while active allocations exist. |
| Stale admin form | `version` check gives `CONCURRENT_MODIFICATION`. |
| Bulk allocation across bookings | Bookings ascending → rooms ascending → pools ascending. |

Building and floor `active` flags may only be cleared when all their rooms are inactive (service), so `room.active` alone defines stock.

### 7.9 Isolation

Default `REPEATABLE READ`. All inventory decisions use locking reads (`FOR UPDATE`), which read the latest committed data. Work-finding scans are plain reads, and their results are always re-validated under lock (L4). Optimistic `version` columns protect admin forms from lost updates (`CONCURRENT_MODIFICATION`).

---

## 8. Other design notes

### 8.1 Registration-open evaluation (D1)

`open = registration_mode = 'SCHEDULED' AND opens_at <= now_utc < closes_at AND a LOCKED pricing_version exists`. Pause sets `PAUSED`; reopen sets `SCHEDULED`; extending or reducing edits `closes_at`. Each change writes `audit_log` (`REGISTRATION_WINDOW_CHANGED` / `REGISTRATION_MODE_CHANGED`) with before/after values and a reason.

### 8.2 Payment status versus booking status

`booking.booking_status` and `booking.payment_status` are independent columns, updated in the same transaction by the payment service. The detailed truth lives in `payment_transaction` and `refund_record`.

### 8.3 Duplicate participant warning (D6)

The duplicate check is a query on `participant (full_name, church_name, place)` with case-insensitive collation. It produces an `admin_notification` (`DUPLICATE_PARTICIPANT_SUSPECTED`, deduplicated). Nothing is ever merged.

### 8.4 Append-only and lock enforcement without triggers

Triggers are deliberately **not** used. With binary logging on (the MySQL 8 default), creating triggers usually requires `SUPER` or `log_bin_trust_function_creators`, which managed hosts often deny. Instead:

- Snapshot and audit entities are `@Immutable` in JPA.
- In production the application DB user is granted `SELECT, INSERT` only on `audit_log`, `booking_price_snapshot`, `participant_charge` and `charge_line`.
- Pricing updates use `WHERE status = 'DRAFT'`.

Triggers can be added later if the host permits.

### 8.5 Privacy

The public lookup reads only `participant.full_name, church_name, place`, `booking.payment_status`/status and the accommodation night/allocation/room names. Security events store HMAC hashes, never raw mobile numbers. Webhook payloads are stored only for valid signatures and are subject to the retention policy (A16).

---

## 9. Reporting support (`R__reporting_views.sql`)

**A8 filter, used by every view:** a registration is a booking with `booking_status IN ('CONFIRMED','PAYMENT_REVIEW')`. `PENDING_PAYMENT` (in checkout or abandoned) is never counted. Live checkouts appear only as `held_quantity` on the inventory views. `CANCELLED` appears only in financial views. `PAYMENT_REVIEW` is reported in its own columns, never merged into confirmed totals (B3).

| View | Purpose | Booking filter |
|---|---|---|
| `v_inventory_status` | Pool counters and `available_quantity` per night/type/pool | n/a (counters) |
| `v_inventory_reconciliation` | Each counter versus its detail rows and Σ active room stock; `is_consistent = 0` raises `INVENTORY_DISCREPANCY` | n/a |
| `v_attendance_by_date` | Participants per camp date: confirmed (adult/child) and paid-under-review | CONFIRMED; PAYMENT_REVIEW separately |
| `v_accommodation_demand` | Participant-nights per night/type/pool | CONFIRMED; PAYMENT_REVIEW separately |
| `v_room_occupancy` | Per room and night: stock, active allocations, remaining | allocations exist only for confirmed nights |
| `v_unallocated_queue` | Confirmed nights without an active allocation | CONFIRMED |
| `v_booking_financials` | Original vs current payable, captured, refunded, collected, **balance** (+ to collect, − to refund) | CONFIRMED, PAYMENT_REVIEW, CANCELLED |
| `v_subsidy_summary` | Accommodation gross/subsidy/net by night/type from each booking's current price revision | CONFIRMED (subsidy actually provided) |
| `v_integrity_exceptions` | Service-level rules that the schema cannot express (§7.8); any row raises `INVENTORY_DISCREPANCY` | n/a |

```sql
CREATE OR REPLACE VIEW v_inventory_status AS
SELECT p.id AS pool_id, p.night_date, p.accommodation_type, p.pool_code, p.total_quantity,
       p.held_quantity, p.paid_unallocated_quantity, p.allocated_quantity, p.available_quantity
FROM inventory_pool p;

CREATE OR REPLACE VIEW v_inventory_reconciliation AS
SELECT p.id AS pool_id, p.night_date, p.accommodation_type, p.pool_code,
       p.total_quantity,            COALESCE(rs.qty, 0) AS expected_total,
       p.held_quantity,             COALESCE(hq.qty, 0) AS expected_held,
       p.paid_unallocated_quantity, COALESCE(uq.qty, 0) AS expected_paid_unallocated,
       p.allocated_quantity,        COALESCE(aq.qty, 0) AS expected_allocated,
       (p.total_quantity = COALESCE(rs.qty, 0) AND p.held_quantity = COALESCE(hq.qty, 0)
        AND p.paid_unallocated_quantity = COALESCE(uq.qty, 0) AND p.allocated_quantity = COALESCE(aq.qty, 0)) AS is_consistent
FROM inventory_pool p
LEFT JOIN (SELECT 'BED' AS accommodation_type, 'FAMILY' AS pool_code, SUM(bed_stock) AS qty
             FROM room WHERE active AND gender_policy = 'FAMILY'
           UNION ALL
           SELECT 'MAT', gender_policy, SUM(mat_stock)
             FROM room WHERE active AND gender_policy IN ('MALE','FEMALE') GROUP BY gender_policy) rs
       ON rs.accommodation_type = p.accommodation_type AND rs.pool_code = p.pool_code
LEFT JOIN (SELECT i.inventory_pool_id, COUNT(*) AS qty                       -- units of ACTIVE holds
             FROM accommodation_hold_item i JOIN accommodation_hold h ON h.id = i.hold_id
            WHERE h.status = 'ACTIVE' GROUP BY i.inventory_pool_id) hq
       ON hq.inventory_pool_id = p.id
LEFT JOIN (SELECT n.night_date, n.accommodation_type, n.pool_code, COUNT(*) AS qty   -- confirmed, no active room
             FROM participant_accommodation_night n
             LEFT JOIN room_allocation a ON a.active_accommodation_night_id = n.id
            WHERE n.status = 'CONFIRMED' AND a.id IS NULL
            GROUP BY n.night_date, n.accommodation_type, n.pool_code) uq
       ON uq.night_date = p.night_date AND uq.accommodation_type = p.accommodation_type AND uq.pool_code = p.pool_code
LEFT JOIN (SELECT night_date, accommodation_type, pool_code, COUNT(*) AS qty
             FROM room_allocation WHERE status = 'ACTIVE'
            GROUP BY night_date, accommodation_type, pool_code) aq
       ON aq.night_date = p.night_date AND aq.accommodation_type = p.accommodation_type AND aq.pool_code = p.pool_code;

CREATE OR REPLACE VIEW v_attendance_by_date AS
SELECT c.camp_date,
       COALESCE(x.confirmed, 0) AS confirmed_participants,
       COALESCE(x.confirmed_adults, 0) AS confirmed_adults,
       COALESCE(x.confirmed_children, 0) AS confirmed_children,
       COALESCE(x.under_review, 0) AS paid_under_review_participants
FROM camp_date c
LEFT JOIN (SELECT a.camp_date,
                  SUM(b.booking_status = 'CONFIRMED') AS confirmed,
                  SUM(b.booking_status = 'CONFIRMED' AND p.age_category = 'ADULT') AS confirmed_adults,
                  SUM(b.booking_status = 'CONFIRMED' AND p.age_category = 'CHILD') AS confirmed_children,
                  SUM(b.booking_status = 'PAYMENT_REVIEW') AS under_review
             FROM participant_attendance a
             JOIN participant p ON p.id = a.participant_id AND p.participant_status = 'ACTIVE'
             JOIN booking b ON b.id = p.booking_id AND b.booking_status IN ('CONFIRMED','PAYMENT_REVIEW')
            GROUP BY a.camp_date) x ON x.camp_date = c.camp_date;

CREATE OR REPLACE VIEW v_accommodation_demand AS
SELECT n.night_date, n.accommodation_type, n.pool_code,
       SUM(n.status = 'CONFIRMED') AS confirmed_nights,
       SUM(n.status = 'PAYMENT_REVIEW') AS under_review_nights
FROM participant_accommodation_night n
WHERE n.status IN ('CONFIRMED','PAYMENT_REVIEW')           -- PENDING (unpaid) excluded: A8
GROUP BY n.night_date, n.accommodation_type, n.pool_code;

CREATE OR REPLACE VIEW v_room_occupancy AS
SELECT r.id AS room_id, r.room_code, r.gender_policy, r.active, r.physical_capacity, r.bed_stock, r.mat_stock,
       cn.night_date,
       COALESCE(SUM(a.accommodation_type = 'BED'), 0) AS beds_allocated,
       COALESCE(SUM(a.accommodation_type = 'MAT'), 0) AS mats_allocated,
       r.bed_stock - COALESCE(SUM(a.accommodation_type = 'BED'), 0) AS beds_remaining,
       r.mat_stock - COALESCE(SUM(a.accommodation_type = 'MAT'), 0) AS mats_remaining
FROM room r
CROSS JOIN camp_night cn
LEFT JOIN room_allocation a ON a.room_id = r.id AND a.night_date = cn.night_date AND a.status = 'ACTIVE'
GROUP BY r.id, cn.night_date;

CREATE OR REPLACE VIEW v_unallocated_queue AS
SELECT n.id AS accommodation_night_id, n.night_date, n.accommodation_type, n.pool_code,
       p.id AS participant_id, p.full_name, p.gender, p.age_category, p.accommodation_preference,
       b.id AS booking_id, b.public_reference
FROM participant_accommodation_night n
JOIN participant p ON p.id = n.participant_id
JOIN booking b ON b.id = p.booking_id
LEFT JOIN room_allocation a ON a.active_accommodation_night_id = n.id
WHERE n.status = 'CONFIRMED' AND b.booking_status = 'CONFIRMED' AND a.id IS NULL;

CREATE OR REPLACE VIEW v_booking_financials AS
SELECT b.id AS booking_id, b.public_reference, b.booking_status, b.payment_status,
       s1.payable_total_paise AS original_payable_paise,
       b.payable_total_paise  AS current_payable_paise,
       COALESCE(pt.qty, 0) AS captured_paise,
       COALESCE(rf.qty, 0) AS refunded_paise,
       COALESCE(mc.qty, 0) AS collected_paise,
       CASE WHEN b.booking_status = 'CANCELLED' THEN 0 ELSE b.payable_total_paise END
         - (COALESCE(pt.qty, 0) + COALESCE(mc.qty, 0) - COALESCE(rf.qty, 0)) AS balance_paise   -- + collect, − refund
FROM booking b
JOIN booking_price_snapshot s1 ON s1.booking_id = b.id AND s1.revision_no = 1
LEFT JOIN (SELECT booking_id, SUM(amount_paise) AS qty FROM payment_transaction WHERE status = 'CAPTURED' GROUP BY booking_id) pt
       ON pt.booking_id = b.id
LEFT JOIN (SELECT booking_id, SUM(amount_paise) AS qty FROM refund_record WHERE status = 'PROCESSED' GROUP BY booking_id) rf
       ON rf.booking_id = b.id
LEFT JOIN (SELECT booking_id, SUM(amount_paise) AS qty FROM manual_collection GROUP BY booking_id) mc
       ON mc.booking_id = b.id
WHERE b.booking_status IN ('CONFIRMED','PAYMENT_REVIEW','CANCELLED');

CREATE OR REPLACE VIEW v_subsidy_summary AS
SELECT l.night_date, l.accommodation_type, COUNT(*) AS nights,
       SUM(l.gross_paise) AS gross_paise, SUM(l.subsidy_paise) AS subsidy_paise, SUM(l.net_paise) AS net_paise
FROM charge_line l
JOIN participant_charge c ON c.id = l.participant_charge_id
JOIN booking_price_snapshot s ON s.id = c.snapshot_id
JOIN booking b ON b.id = s.booking_id AND s.revision_no = b.current_price_revision
WHERE l.line_type = 'ACCOMMODATION' AND b.booking_status = 'CONFIRMED'
GROUP BY l.night_date, l.accommodation_type;

CREATE OR REPLACE VIEW v_integrity_exceptions AS
SELECT 'ENTITLEMENT_PARTICIPANT_MISMATCH' AS issue, 'participant_accommodation_night' AS entity_type,
       n.id AS entity_id, p.booking_id
  FROM participant_accommodation_night n JOIN participant p ON p.id = n.participant_id
 WHERE n.status <> 'CANCELLED'
   AND (p.participant_status <> 'ACTIVE' OR NOT (n.accommodation_type <=> p.accommodation_type)
        OR n.pool_code <> CASE p.accommodation_type WHEN 'BED' THEN 'FAMILY' ELSE p.mat_dormitory END)
UNION ALL
SELECT 'NIGHT_STATUS_BOOKING_MISMATCH', 'participant_accommodation_night', n.id, b.id
  FROM participant_accommodation_night n JOIN participant p ON p.id = n.participant_id JOIN booking b ON b.id = p.booking_id
 WHERE (n.status = 'CONFIRMED' AND b.booking_status <> 'CONFIRMED')
    OR (n.status = 'PAYMENT_REVIEW' AND b.booking_status <> 'PAYMENT_REVIEW')
    OR (n.status = 'PENDING' AND b.booking_status <> 'PENDING_PAYMENT')
UNION ALL
SELECT 'HOLD_ITEM_OTHER_BOOKING', 'accommodation_hold_item', i.id, h.booking_id
  FROM accommodation_hold_item i JOIN accommodation_hold h ON h.id = i.hold_id
  JOIN participant_accommodation_night n ON n.id = i.accommodation_night_id JOIN participant p ON p.id = n.participant_id
 WHERE p.booking_id <> h.booking_id
UNION ALL
SELECT 'ALLOCATION_ON_UNCONFIRMED_ENTITLEMENT', 'room_allocation', a.id, p.booking_id
  FROM room_allocation a JOIN participant_accommodation_night n ON n.id = a.accommodation_night_id
  JOIN participant p ON p.id = a.participant_id
 WHERE a.status = 'ACTIVE' AND n.status <> 'CONFIRMED'
UNION ALL
SELECT 'ALLOCATION_ROOM_MISMATCH', 'room_allocation', a.id, p.booking_id
  FROM room_allocation a JOIN room r ON r.id = a.room_id JOIN participant p ON p.id = a.participant_id
 WHERE a.status = 'ACTIVE' AND (r.gender_policy <> a.pool_code OR NOT r.active)
UNION ALL
SELECT 'ROOM_OVER_STOCK', 'room', o.room_id, NULL
  FROM (SELECT room_id, night_date, SUM(accommodation_type = 'BED') AS beds, SUM(accommodation_type = 'MAT') AS mats
          FROM room_allocation WHERE status = 'ACTIVE' GROUP BY room_id, night_date) o
  JOIN room r ON r.id = o.room_id
 WHERE o.beds > r.bed_stock OR o.mats > r.mat_stock OR o.beds + o.mats > r.physical_capacity;
```

Report exports write `audit_log` rows with `action = 'REPORT_EXPORTED'` and the applied filters. The indexes listed in §5 cover these views' grouping and filter columns.

---

## 10. Operational jobs touching the schema

| Job | Tables | Frequency |
|---|---|---|
| Hold expiry | `accommodation_hold`, `inventory_pool` (plain-read scan, then `expireHold` per hold, §7.2–7.3) | Every 15 s + synchronous pre-step at checkout |
| Payment reconciliation | `payment_order`, `payment_transaction`, `payment_reconciliation_log`, `payment_review_case` | Every 5 min for orders `CREATED/ATTEMPTED` older than ~15 min |
| Email outbox | `email_outbox`: claim rows with `FOR UPDATE SKIP LOCKED` + mark `SENDING` in one short transaction; send outside it (L4); exponential backoff | Every 30 s |
| Inventory reconciliation | `v_inventory_reconciliation`, `v_integrity_exceptions` → `admin_notification` | Every 15 min |
| Webhook retry | `payment_webhook_event` in `RECEIVED`/`FAILED` → §7.5 routine | With payment reconciliation |
| Housekeeping | expired `idempotency_record`, old `security_event` rows | Daily |

---

## 11. Differences from `09-DATABASE-DESIGN.md`

| Doc 09 | This proposal | Why |
|---|---|---|
| `inventory_pool (night, type)` | Adds `pool_code` (MALE/FEMALE/FAMILY) | Approved gender-based holds and gender model |
| `room_night_capacity` per room/night/type | Removed; stock on `room`, occupancy from `room_allocation` | D4: stock configured once; single source of truth, no drift |
| `price_rule` rows | Six explicit columns on `pricing_version` | Fixed price model; enables subsidy ≤ gross CHECKs |
| `participant.needs_accommodation` + `participant_mobile` | `accommodation_type NULL` = none; additional mobile on `booking` | Removes redundant flag; decision 3 |
| `participant_accommodation` | `participant_accommodation_night` with `pool_code` + `status` | Per-night entitlement lifecycle drives counters, holds and allocation |
| Single price snapshot | Revisioned snapshots + `booking_modification` | D9 |
| — | `payment_review_case`, `admin_notification`, `manual_collection`, `idempotency_record`, `security_event`, `email_outbox` | D9, D10, idempotency, abuse monitoring, outbox |

---

## 12. Decisions and remaining assumptions

**Approved (21 Dec 2026), reflected in the DDL above:**

| # | Decision | Where enforced |
|---|---|---|
| A1 | Gender options: Male and Female only | `ck_participant_gender` |
| A2 | Anyone may request a Bed; all beds come from the single `BED/FAMILY` pool; admin places people | `ck_pool_combo`, `ck_accom_night_combo` |
| A3 | A child on a mat may choose the Men's or Women's dormitory to stay with a parent. The question is asked only when the booking's mat requests include both genders; otherwise the child's own gender applies. Adults always use their own gender's dormitory | `participant.mat_dormitory`, `ck_participant_adult_dorm`, `ck_participant_dorm_iff_mat`; children may choose either dormitory independently (clarification below) |
| A4 | Family rooms: beds only | `ck_room_family_beds_only` |
| A5 | Allocation only to a room matching the reserved pool; to change pool, admin edits the booking | Allocation service under the room lock; `v_integrity_exceptions` (§7.8) |
| A8 | Without confirmed payment nothing is registered. A checkout may hold accommodation for 5 minutes; the hold is released if payment is not verified in time; unpaid bookings never appear in lookup, counts or reports; the user may retry with fresh availability and a new hold (clarified 21 Dec 2026) | §3.5 lifecycle; `expireHold` (§7.2); retry (§7.4); A8 filter in every view (§9) |
| A9 | Payment verified after registration closes: confirm if available and inform admin | §7.5; notification `PAYMENT_AFTER_REGISTRATION_CLOSE` |
| A9b | Late-payment re-reservation is all-or-nothing across the booking's nights | §7.5 |

**A3 clarification (approved 22 Dec 2026):** children may choose either dormitory independently, even without an adult from the booking requesting a mat; admins allocate them according to the selected dormitory. The server no longer requires both genders to be present among the booking's mat requests. No schema change.

**Decisions arising from v0.3 (approved 22 Dec 2026; none changes the schema):**

| # | Question | Proposed |
|---|---|---|
| B1 | May an unpaid booking start a **new** payment attempt after registration closes? | **No.** A new attempt (new hold, new order) requires registration to be open. A payment on an order created before the close still follows A9. |
| B2 | Should admins see unpaid (`PENDING_PAYMENT`) bookings? | **Yes, for support only:** in booking search, hidden by default, labelled "Unpaid – not registered", never in reports or exports. |
| B3 | How are `PAYMENT_REVIEW` bookings (paid, accommodation not re-reserved) counted? | **Separately**, as "paid – under review", never inside confirmed totals (§9). |
| B4 | A captured payment arrives for a `CANCELLED` booking | **Review case** `CANCELLED_BOOKING_PAYMENT` + notification. The admin reinstates the booking (subject to availability) or records a refund. Never automatic; payment never discarded. |

**Non-blocking (proposed defaults; can be settled later):**

| # | Assumption | Proposed |
|---|---|---|
| A6 | `CLOSED_PERMANENTLY` | Terminal: can be reopened through the UI |
| A7 | Meaning of "closes 23:59" | **Approved 22 Dec 2026.** Accept submissions up to 23:59:59.999 IST (stored as exclusive instant 16 Jan 00:00 IST). Admin edits the closing minute; stored value = minute + 1 min |
| A10 | Admin sessions | Server-side session cookie (HttpOnly, Secure, SameSite) + CSRF; Spring Session JDBC tables added in a later migration only if multiple app instances or restart-proof sessions are required. Password reset: admin-initiated reset by another admin; the token table is kept for future self-service |
| A11 | Lookup statuses shown | `CONFIRMED`, `PAYMENT_REVIEW` ("payment received – under review"), `CANCELLED`; `PENDING_PAYMENT` hidden, because nothing is registered until paid (A8) |
| A12 | `manual_collection` table | Needed to record extra amounts collected after D9 edits |
| A13 | Validation bounds | Age 0–120; name ≤ 100, church ≤ 150, place ≤ 100 characters |
| A14 | Pricing as six columns | Replaces doc 09 `price_rule` rows |
| A15 | Hold duration | Stays an environment setting (default 5 minutes), not a DB column |
| A16 | Retention | Webhook payloads 180 days; security events 90 days; business, financial and audit records per organiser policy (still open) |
| A17 | Table-name case (corrected in v0.3) | **Production does not need to match the Windows setting.** Keep the Linux default `lower_case_table_names=0`; do not change Linux initialisation. Every identifier (schema, tables, views, columns in native SQL, Flyway history table, JPA `@Table`/`@JoinTable` names) is lowercase, and with lowercase-only names `0` and `1` behave identically. The only risk is a mixed-case reference that Windows (`1`) silently accepts and Linux (`0`) rejects, so: (a) migrations and native queries use lowercase only; (b) Hibernate keeps its default snake_case naming; (c) before go-live, run the Flyway migrations and test suite once against a Linux MySQL 8.0 (staging). v0.2 wrongly said production must use the same value |

---

## 13. Validation plan before turning this into migrations

1. Execute V1–V11 + views against `family_camp_test` (MySQL 8.0.39); confirm every `CHECK`, generated column and `REGEXP_LIKE` is accepted.
2. Flyway migrate from empty, then `spring.jpa.hibernate.ddl-auto=validate` against JPA entities.
3. Constraint tests: oversell `UPDATE` rejected; second active hold rejected; second active allocation rejected; forged webhook cannot block a genuine event; non-zero modification difference cannot be `NOT_REQUIRED`.
4. Concurrency tests on real MySQL: N parallel checkouts for the last unit → exactly one succeeds; expiry worker running concurrently with late payment → counters reconcile.
5. Before go-live: run migrations and the test suite once on a Linux MySQL 8.0 with default `lower_case_table_names=0` (A17).

**v0.3 validation results:** see §14.3.

---

## 14. Changes in v0.3

### 14.1 Issues found in v0.2

| # | Area | Issue | Severity |
|---|---|---|---|
| I1 | Holds vs registration (A8) | The lifecycle never clearly separated a temporary hold from a registration. Views were described without a booking filter (`v_accommodation_demand` would have counted unpaid `PENDING` nights), and retry was mentioned but not designed. | Medium |
| I2 | Expiry worker | `SELECT … FOR UPDATE SKIP LOCKED` on holds locked the hold **before** the booking, against the global order. Processing each hold "in its own transaction" then either held locks across transactions or made the initial lock pointless. | High |
| I3 | Payment path | `payment_transaction` (FK → `booking.id`) was inserted **before** the booking was locked. The FK check takes a shared lock on the booking row, so two concurrent sources for the same booking (e.g. callback and webhook for two attempts) deadlock via S→X upgrade. Reproduced on MySQL 8.0.39 (§14.3). No general rule required parents to be locked before child inserts. | High |
| I4 | Payment vs retry | With several payment attempts, paying an **older** order while a newer attempt's hold was active could re-reserve on top of the active hold (double reservation). | High |
| I5 | Payment, hold just expired | "Release still-counted units, then re-reserve" created an unnecessary release/re-take window. | Low |
| I6 | Webhooks | UNIQUE `payload_sha256` is not a documented identity. It does not reliably catch redeliveries, and could in principle drop a genuine distinct event. | Medium |
| I7 | Payment review | `ORPHAN_PAYMENT` could not be stored: `payment_review_case.booking_id` and `payment_transaction.booking_id` are NOT NULL, but an orphan payment has no booking. | Medium |
| I8 | Room allocation | `participant_id`, `night_date` and `accommodation_type` were independent FKs, so an allocation could disagree with its entitlement (e.g. MAT allocation of a BED entitlement, or another participant's id). Pool code was absent. | High |
| I9 | Hold items | `inventory_pool_id` was not tied to the entitlement's night/type/pool, so an item could count against the wrong pool. | High |
| I10 | Entitlement identity | Night rows could be updated in place (type/pool), silently invalidating hold and allocation history. | Medium |
| I11 | Cross-booking links | Nothing ensured that a payment transaction, refund, review case or manual collection referenced rows of the **same** booking. | Medium |
| I12 | A17 | Wrongly required production to use `lower_case_table_names=1`. | Low (documentation) |

### 14.2 Corrections

| Issue | Correction |
|---|---|
| I1 | §3.5 lifecycle and visibility table; retry flow (§7.4); A8 filter written into actual view SQL (§9); decisions B1–B3 |
| I2 | Plain-read scan + `expireHold`: booking `SKIP LOCKED` → hold → pools, conditional update, one transaction (§7.2–7.3) |
| I3 | Locking rules L1–L7 (§7.1), especially L3 (parent locked before child insert); per-flow lock table |
| I4 | Payment converts the booking's single `ACTIVE` hold, whichever attempt created it; a retry reuses or closes the old hold first (§7.4–7.5) |
| I5 | An `ACTIVE` hold is converted even if just past `expires_at`; shown equivalent to D10 (§7.5) |
| I6 | `uk_webhook_payload` replaced by non-unique `ix_webhook_payload`; three-layer idempotency (§7.7) |
| I7 | `ORPHAN_PAYMENT` → `admin_notification` `UNMATCHED_PAYMENT`; new review reason `CANCELLED_BOOKING_PAYMENT`, resolution `BOOKING_REINSTATED`, result `CANCELLED_BOOKING` |
| I8 | `room_allocation.pool_code` + `ck_allocation_combo`; single composite `fk_allocation_entitlement`; room policy/stock under room lock; `v_integrity_exceptions` |
| I9 | Hold item carries night/type/pool; composite `fk_hold_item_night` + `fk_hold_item_pool` |
| I10 | Entitlement identity immutable; `uk_accom_night_live` replaces `uk_accom_night` so a change = cancel + new row |
| I11 | Composite `(…_id, booking_id)` FKs for `payment_order→hold`, `payment_transaction→order`, `refund_record→{transaction, modification, review}`, `payment_review_case→transaction`, `manual_collection→modification` |
| I12 | A17 rewritten (§12) |
| — | Also: `ck_hold_close_reason`; expiry every 15 s; outbox claim clarified; webhook retry job |

### 14.3 Validation of v0.3 on MySQL 8.0.39 (`family_camp_test`)

Run on 21–22 Dec 2026 against `family_camp_test` (MySQL 8.0.39, `log_bin=1`, `lower_case_table_names=1`, REPEATABLE READ). The DDL and views were extracted verbatim from §5 and §9 of this document.

| Check | Result |
|---|---|
| §5 DDL | 33 tables, 102 CHECK constraints, 52 foreign keys created without error; 0 mixed-case table names |
| §9 views | 9 views created and queried without error (`ONLY_FULL_GROUP_BY` on) |
| Constraint tests T01–T55 (v0.2 suite, adapted to v0.3 columns) | All 55 behave as expected, each rejection by its intended constraint |
| New tests T56–T73 | All as expected. Wrong-pool hold item → `fk_hold_item_pool`; wrong pool code copied → `fk_hold_item_night`; BED allocation of a MAT entitlement, another participant's id, wrong night → `fk_allocation_entitlement`; MAT/FAMILY → `ck_allocation_combo`; cancel + new live night OK, second live row → `uk_accom_night_live`; cross-booking transaction / refund / order-hold / review case → their composite FKs; `EXPIRED` with `PAID` reason → `ck_hold_close_reason`; `ORPHAN_PAYMENT` → `ck_review_reason`; two valid events with identical payload but different event ids → accepted |
| A8 view tests T74–T76 | An unpaid booking's participant is absent from `v_attendance_by_date` (17 Jan confirmed = 0) and appears after `CONFIRMED` (= 1). A `PENDING` night is absent from `v_accommodation_demand` |
| Integrity views T77–T78 | `v_integrity_exceptions` flagged the planted mismatched night (entitlement ↔ participant, night ↔ booking status). `v_inventory_reconciliation` flagged hand-set counters (`is_consistent = 0`) |
| C1: expiry vs payment, concurrent sessions | Payment held the booking lock for 3 s. Worker attempt 1 got no lock (`SKIP LOCKED`) and released nothing; attempt 2 got the lock, saw `CONVERTED` and released nothing. Final: booking `CONFIRMED`, hold `CONVERTED`, `held 0`, `paid_unallocated 1`, `available 0` — exactly one movement |
| C2: expiry, then a competitor takes the freed unit, then late payment | Worker released 1; competitor held the last unit; late payment found `available 0` and went to `PAYMENT_REVIEW`. Pool total 1 / held 1 / paid 0: no overbooking |
| C3: FK lock order (L3) | Child insert with FK → `booking.id`, then `booking FOR UPDATE`, in two sessions: **ERROR 1213 deadlock**. Booking locked first, then insert: both succeed, serialised ~2 s apart. A composite FK to a secondary unique key (`uk_pool_identity`) did not lock the pool's clustered row, so that variant did not deadlock |
| Correct-order checkouts (pool `FOR UPDATE` first) | Both committed; counters reconciled (`v_inventory_reconciliation` consistent for the pools used) |
| Cleanup | All validation tables and views dropped; `family_camp_test` holds only `flyway_schema_history`; `family_camp` untouched (0 tables) |
