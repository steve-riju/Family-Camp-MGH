-- D6 duplicate participant warnings: an admin may mark a suspected pair as "not a duplicate" (reason, audited).
-- Additive only: one new table; no existing table or row is changed.
CREATE TABLE duplicate_dismissal (
  id                   BIGINT       NOT NULL AUTO_INCREMENT,
  participant_low_id   BIGINT       NOT NULL,           -- the pair, smaller participant id first
  participant_high_id  BIGINT       NOT NULL,
  reason               VARCHAR(500) NOT NULL,
  dismissed_by         BIGINT       NOT NULL,
  dismissed_at         DATETIME(3)  NOT NULL DEFAULT CURRENT_TIMESTAMP(3),
  PRIMARY KEY (id),
  UNIQUE KEY uk_dup_pair (participant_low_id, participant_high_id),
  KEY ix_dup_high (participant_high_id),
  CONSTRAINT fk_dup_low FOREIGN KEY (participant_low_id) REFERENCES participant (id),
  CONSTRAINT fk_dup_high FOREIGN KEY (participant_high_id) REFERENCES participant (id),
  CONSTRAINT fk_dup_admin FOREIGN KEY (dismissed_by) REFERENCES admin_user (id),
  CONSTRAINT ck_dup_pair_order CHECK (participant_low_id < participant_high_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
