-- V2 — Camp settings and pricing
-- Source: docs/17-DATABASE-SCHEMA-PROPOSAL.md v0.3 (approved 22 Dec 2026), section 5.
-- Never edit after it has been applied anywhere; change the schema with a new migration.

CREATE TABLE camp_date (                               -- attendance days (15, 16, 17 Jan)
  camp_date   DATE     NOT NULL,
  sort_order  TINYINT  NOT NULL,
  PRIMARY KEY (camp_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE camp_night (                              -- accommodation nights (15, 16 Jan); separate from camp_date
  night_date  DATE     NOT NULL,
  sort_order  TINYINT  NOT NULL,
  PRIMARY KEY (night_date)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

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
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
