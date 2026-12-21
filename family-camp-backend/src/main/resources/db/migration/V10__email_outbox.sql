-- V10 — Email outbox
-- Source: docs/17-DATABASE-SCHEMA-PROPOSAL.md v0.3 (approved 22 Dec 2026), section 5.
-- Never edit after it has been applied anywhere; change the schema with a new migration.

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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
