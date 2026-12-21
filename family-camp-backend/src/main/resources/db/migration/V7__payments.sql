-- V7 — Razorpay payments, webhooks, reconciliation, review
-- Source: docs/17-DATABASE-SCHEMA-PROPOSAL.md v0.3 (approved 22 Dec 2026), section 5.
-- Never edit after it has been applied anywhere; change the schema with a new migration.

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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
