-- V3 — Accommodation structure and inventory pools
-- Source: docs/17-DATABASE-SCHEMA-PROPOSAL.md v0.3 (approved 22 Dec 2026), section 5.
-- Never edit after it has been applied anywhere; change the schema with a new migration.

CREATE TABLE building (
  id          BIGINT       NOT NULL AUTO_INCREMENT,
  name        VARCHAR(100) NOT NULL,
  notes       VARCHAR(500) NULL,
  active      BOOLEAN      NOT NULL DEFAULT TRUE,
  sort_order  INT          NOT NULL DEFAULT 0,
  created_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at  DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  version     INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_building_name (name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE floor (
  id           BIGINT      NOT NULL AUTO_INCREMENT,
  building_id  BIGINT      NOT NULL,
  name         VARCHAR(50) NOT NULL,
  active       BOOLEAN     NOT NULL DEFAULT TRUE,
  sort_order   INT         NOT NULL DEFAULT 0,
  created_at   DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at   DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  version      INT         NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_floor_name (building_id, name),
  CONSTRAINT fk_floor_building FOREIGN KEY (building_id) REFERENCES building (id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE room (
  id                 BIGINT       NOT NULL AUTO_INCREMENT,
  floor_id           BIGINT       NOT NULL,
  room_code          VARCHAR(30)  NOT NULL,
  gender_policy      VARCHAR(16)  NOT NULL,
  physical_capacity  INT          NOT NULL,
  bed_stock          INT          NOT NULL DEFAULT 0,   -- configured once; applies to EACH night (D4)
  mat_stock          INT          NOT NULL DEFAULT 0,   -- configured once; applies to EACH night (D4)
  active             BOOLEAN      NOT NULL DEFAULT TRUE,
  notes              VARCHAR(500) NULL,
  created_at         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  updated_at         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  version            INT          NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_room_code (floor_id, room_code),
  KEY ix_room_policy_active (gender_policy, active),
  CONSTRAINT fk_room_floor FOREIGN KEY (floor_id) REFERENCES floor (id),
  CONSTRAINT ck_room_policy CHECK (gender_policy IN ('MALE','FEMALE','FAMILY')),
  CONSTRAINT ck_room_nonneg CHECK (physical_capacity >= 0 AND bed_stock >= 0 AND mat_stock >= 0),
  CONSTRAINT ck_room_capacity CHECK (bed_stock + mat_stock <= physical_capacity),          -- D3/D4
  CONSTRAINT ck_room_beds_family_only CHECK (gender_policy = 'FAMILY' OR bed_stock = 0),   -- men's/women's: mats only
  CONSTRAINT ck_room_family_beds_only CHECK (gender_policy <> 'FAMILY' OR mat_stock = 0)   -- A4: family rooms: beds only
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE inventory_pool (
  id                          BIGINT      NOT NULL AUTO_INCREMENT,
  night_date                  DATE        NOT NULL,
  accommodation_type          VARCHAR(8)  NOT NULL,
  pool_code                   VARCHAR(16) NOT NULL,
  total_quantity              INT         NOT NULL DEFAULT 0,   -- Σ matching active room stock
  held_quantity               INT         NOT NULL DEFAULT 0,   -- active 5-minute holds
  paid_unallocated_quantity   INT         NOT NULL DEFAULT 0,   -- paid, awaiting manual room allocation
  allocated_quantity          INT         NOT NULL DEFAULT 0,   -- active room allocations
  available_quantity          INT GENERATED ALWAYS AS
      (total_quantity - held_quantity - paid_unallocated_quantity - allocated_quantity) VIRTUAL,
  updated_at                  DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3),
  version                     INT         NOT NULL DEFAULT 0,
  PRIMARY KEY (id),
  UNIQUE KEY uk_pool (night_date, accommodation_type, pool_code),
  UNIQUE KEY uk_pool_identity (id, night_date, accommodation_type, pool_code),   -- target of hold-item composite FK
  CONSTRAINT fk_pool_night FOREIGN KEY (night_date) REFERENCES camp_night (night_date),
  CONSTRAINT ck_pool_type CHECK (accommodation_type IN ('BED','MAT')),
  CONSTRAINT ck_pool_code CHECK (pool_code IN ('MALE','FEMALE','FAMILY')),
  CONSTRAINT ck_pool_combo CHECK ((accommodation_type = 'BED' AND pool_code = 'FAMILY')
                               OR  accommodation_type = 'MAT'),
  CONSTRAINT ck_pool_nonneg CHECK (total_quantity >= 0 AND held_quantity >= 0
                               AND paid_unallocated_quantity >= 0 AND allocated_quantity >= 0),
  CONSTRAINT ck_pool_no_overbooking CHECK
      (held_quantity + paid_unallocated_quantity + allocated_quantity <= total_quantity)     -- THE guarantee
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
