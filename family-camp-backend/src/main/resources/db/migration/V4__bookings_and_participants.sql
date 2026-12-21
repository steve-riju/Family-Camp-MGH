-- V4 — Bookings and participants
-- Source: docs/17-DATABASE-SCHEMA-PROPOSAL.md v0.3 (approved 22 Dec 2026), section 5.
-- Never edit after it has been applied anywhere; change the schema with a new migration.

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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
