-- V11 — Seed reference data
-- Source: docs/17-DATABASE-SCHEMA-PROPOSAL.md v0.3 (approved 22 Dec 2026), section 5.
-- Never edit after it has been applied anywhere; change the schema with a new migration.

INSERT INTO camp_date  (camp_date, sort_order)  VALUES ('2027-01-15',1), ('2027-01-16',2), ('2027-01-17',3);
INSERT INTO camp_night (night_date, sort_order) VALUES ('2027-01-15',1), ('2027-01-16',2);

-- D1/D2 defaults (stored as UTC): opens 26 Dec 2026 00:00 IST; closes after 15 Jan 2027 23:59 IST (A7)
INSERT INTO camp_settings (id, event_name, registration_opens_at, registration_closes_at, registration_mode)
VALUES (1, 'Family Camp 2027', '2026-12-25 18:30:00.000', '2027-01-15 18:30:00.000', 'SCHEDULED');

-- Six pools, total 0 until rooms are configured
INSERT INTO inventory_pool (night_date, accommodation_type, pool_code) VALUES
  ('2027-01-15','MAT','MALE'), ('2027-01-15','MAT','FEMALE'), ('2027-01-15','BED','FAMILY'),
  ('2027-01-16','MAT','MALE'), ('2027-01-16','MAT','FEMALE'), ('2027-01-16','BED','FAMILY');

-- Approved initial prices as an editable DRAFT; admin reviews and locks before go-live
INSERT INTO pricing_version (version_label, status, child_max_age,
  adult_registration_fee_paise, child_registration_fee_paise,
  bed_gross_per_night_paise, bed_subsidy_per_night_paise, mat_gross_per_night_paise, mat_subsidy_per_night_paise)
VALUES ('2027-v1', 'DRAFT', 12, 20000, 10000, 30000, 15000, 10000, 10000);
