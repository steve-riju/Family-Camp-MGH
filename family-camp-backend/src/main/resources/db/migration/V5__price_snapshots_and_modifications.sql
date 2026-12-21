-- V5 — Price snapshots and admin modifications
-- Source: docs/17-DATABASE-SCHEMA-PROPOSAL.md v0.3 (approved 22 Dec 2026), section 5.
-- Never edit after it has been applied anywhere; change the schema with a new migration.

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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
