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
