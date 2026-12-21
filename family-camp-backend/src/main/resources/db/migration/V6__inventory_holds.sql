-- V6 — Five-minute inventory holds
-- Source: docs/17-DATABASE-SCHEMA-PROPOSAL.md v0.3 (approved 22 Dec 2026), section 5.
-- Never edit after it has been applied anywhere; change the schema with a new migration.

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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
