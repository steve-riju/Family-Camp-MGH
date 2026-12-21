-- V1 — Admin, security and audit
-- Source: docs/17-DATABASE-SCHEMA-PROPOSAL.md v0.3 (approved 22 Dec 2026), section 5.
-- Never edit after it has been applied anywhere; change the schema with a new migration.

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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
