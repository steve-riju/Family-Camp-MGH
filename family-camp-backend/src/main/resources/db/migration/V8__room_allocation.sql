-- V8 — Manual room allocation
-- Source: docs/17-DATABASE-SCHEMA-PROPOSAL.md v0.3 (approved 22 Dec 2026), section 5.
-- Never edit after it has been applied anywhere; change the schema with a new migration.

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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
