-- V9 — Refunds and manual collections
-- Source: docs/17-DATABASE-SCHEMA-PROPOSAL.md v0.3 (approved 22 Dec 2026), section 5.
-- Never edit after it has been applied anywhere; change the schema with a new migration.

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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
