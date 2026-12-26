-- V13: voluntary full accommodation payment (subsidy waiver) and voluntary gift offering (approved 26 Dec 2026).
--
-- * subsidy_opt_out: the booking contact chose to pay the full (gross) accommodation amount. One choice per booking,
--   applied to every participant with accommodation. When set, the applied subsidy is 0 and the subsidy that would
--   have applied is kept in *_subsidy_waived_paise, so reports can show how much was waived.
-- * gift_paise: voluntary gift towards camp expenses, per booking, added to the payable total. Never part of a
--   participant charge and never refunded on cancellation (approved).
--
-- Additive only: new columns default to 0 / not opted out, so every existing booking, snapshot, charge and line keeps
-- its amounts (subsidised, no gift). Existing CHECKs are replaced by equivalents that include the gift; for existing
-- rows the gift is 0, so the new rules hold for them unchanged.

ALTER TABLE booking
  ADD COLUMN subsidy_opt_out                     TINYINT(1) NOT NULL DEFAULT 0 AFTER accommodation_subsidy_paise,
  ADD COLUMN accommodation_subsidy_waived_paise  BIGINT     NOT NULL DEFAULT 0 AFTER subsidy_opt_out,
  ADD COLUMN gift_paise                          BIGINT     NOT NULL DEFAULT 0 AFTER accommodation_subsidy_waived_paise;

ALTER TABLE booking
  DROP CHECK ck_booking_payable,
  ADD CONSTRAINT ck_booking_payable CHECK (payable_total_paise =
      registration_total_paise + accommodation_gross_paise - accommodation_subsidy_paise + gift_paise),
  ADD CONSTRAINT ck_booking_gift CHECK (gift_paise >= 0),
  ADD CONSTRAINT ck_booking_waiver CHECK (accommodation_subsidy_waived_paise >= 0
      AND accommodation_subsidy_waived_paise <= accommodation_gross_paise
      AND (subsidy_opt_out = 1 OR accommodation_subsidy_waived_paise = 0)
      AND (subsidy_opt_out = 0 OR accommodation_subsidy_paise = 0));

ALTER TABLE booking_price_snapshot
  ADD COLUMN subsidy_opt_out                     TINYINT(1) NOT NULL DEFAULT 0 AFTER accommodation_subsidy_paise,
  ADD COLUMN accommodation_subsidy_waived_paise  BIGINT     NOT NULL DEFAULT 0 AFTER subsidy_opt_out,
  ADD COLUMN gift_paise                          BIGINT     NOT NULL DEFAULT 0 AFTER accommodation_subsidy_waived_paise;

ALTER TABLE booking_price_snapshot
  DROP CHECK ck_snapshot_payable,
  ADD CONSTRAINT ck_snapshot_payable CHECK (payable_total_paise =
      registration_total_paise + accommodation_gross_paise - accommodation_subsidy_paise + gift_paise),
  ADD CONSTRAINT ck_snapshot_gift CHECK (gift_paise >= 0),
  ADD CONSTRAINT ck_snapshot_waiver CHECK (accommodation_subsidy_waived_paise >= 0
      AND accommodation_subsidy_waived_paise <= accommodation_gross_paise
      AND (subsidy_opt_out = 1 OR accommodation_subsidy_waived_paise = 0)
      AND (subsidy_opt_out = 0 OR accommodation_subsidy_paise = 0));

-- Per participant and per night: net = gross - subsidy is unchanged; the waived subsidy is recorded beside it.
ALTER TABLE participant_charge
  ADD COLUMN accommodation_subsidy_waived_paise BIGINT NOT NULL DEFAULT 0 AFTER accommodation_subsidy_paise,
  ADD CONSTRAINT ck_charge_waiver CHECK (accommodation_subsidy_waived_paise >= 0
      AND accommodation_subsidy_waived_paise <= accommodation_gross_paise
      AND (accommodation_subsidy_waived_paise = 0 OR accommodation_subsidy_paise = 0));

ALTER TABLE charge_line
  ADD COLUMN subsidy_waived_paise BIGINT NOT NULL DEFAULT 0 AFTER subsidy_paise,
  ADD CONSTRAINT ck_line_waiver CHECK (subsidy_waived_paise >= 0 AND subsidy_waived_paise <= gross_paise
      AND (subsidy_waived_paise = 0 OR subsidy_paise = 0)
      AND (line_type = 'ACCOMMODATION' OR subsidy_waived_paise = 0));
