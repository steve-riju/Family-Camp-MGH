-- Repeatable migration: reporting views.
-- Source: docs/17-DATABASE-SCHEMA-PROPOSAL.md v0.3, section 9. Flyway re-runs this file whenever its checksum changes.
-- A8: registrations = booking_status IN ('CONFIRMED','PAYMENT_REVIEW'); PENDING_PAYMENT is never counted.

CREATE OR REPLACE VIEW v_inventory_status AS
SELECT p.id AS pool_id, p.night_date, p.accommodation_type, p.pool_code, p.total_quantity,
       p.held_quantity, p.paid_unallocated_quantity, p.allocated_quantity, p.available_quantity
FROM inventory_pool p;

CREATE OR REPLACE VIEW v_inventory_reconciliation AS
SELECT p.id AS pool_id, p.night_date, p.accommodation_type, p.pool_code,
       p.total_quantity,            COALESCE(rs.qty, 0) AS expected_total,
       p.held_quantity,             COALESCE(hq.qty, 0) AS expected_held,
       p.paid_unallocated_quantity, COALESCE(uq.qty, 0) AS expected_paid_unallocated,
       p.allocated_quantity,        COALESCE(aq.qty, 0) AS expected_allocated,
       (p.total_quantity = COALESCE(rs.qty, 0) AND p.held_quantity = COALESCE(hq.qty, 0)
        AND p.paid_unallocated_quantity = COALESCE(uq.qty, 0) AND p.allocated_quantity = COALESCE(aq.qty, 0)) AS is_consistent
FROM inventory_pool p
LEFT JOIN (SELECT 'BED' AS accommodation_type, 'FAMILY' AS pool_code, SUM(bed_stock) AS qty
             FROM room WHERE active AND gender_policy = 'FAMILY'
           UNION ALL
           SELECT 'MAT', gender_policy, SUM(mat_stock)
             FROM room WHERE active AND gender_policy IN ('MALE','FEMALE') GROUP BY gender_policy) rs
       ON rs.accommodation_type = p.accommodation_type AND rs.pool_code = p.pool_code
LEFT JOIN (SELECT i.inventory_pool_id, COUNT(*) AS qty                       -- units of ACTIVE holds
             FROM accommodation_hold_item i JOIN accommodation_hold h ON h.id = i.hold_id
            WHERE h.status = 'ACTIVE' GROUP BY i.inventory_pool_id) hq
       ON hq.inventory_pool_id = p.id
LEFT JOIN (SELECT n.night_date, n.accommodation_type, n.pool_code, COUNT(*) AS qty   -- confirmed, no active room
             FROM participant_accommodation_night n
             LEFT JOIN room_allocation a ON a.active_accommodation_night_id = n.id
            WHERE n.status = 'CONFIRMED' AND a.id IS NULL
            GROUP BY n.night_date, n.accommodation_type, n.pool_code) uq
       ON uq.night_date = p.night_date AND uq.accommodation_type = p.accommodation_type AND uq.pool_code = p.pool_code
LEFT JOIN (SELECT night_date, accommodation_type, pool_code, COUNT(*) AS qty
             FROM room_allocation WHERE status = 'ACTIVE'
            GROUP BY night_date, accommodation_type, pool_code) aq
       ON aq.night_date = p.night_date AND aq.accommodation_type = p.accommodation_type AND aq.pool_code = p.pool_code;

CREATE OR REPLACE VIEW v_attendance_by_date AS
SELECT c.camp_date,
       COALESCE(x.confirmed, 0) AS confirmed_participants,
       COALESCE(x.confirmed_adults, 0) AS confirmed_adults,
       COALESCE(x.confirmed_children, 0) AS confirmed_children,
       COALESCE(x.under_review, 0) AS paid_under_review_participants
FROM camp_date c
LEFT JOIN (SELECT a.camp_date,
                  SUM(b.booking_status = 'CONFIRMED') AS confirmed,
                  SUM(b.booking_status = 'CONFIRMED' AND p.age_category = 'ADULT') AS confirmed_adults,
                  SUM(b.booking_status = 'CONFIRMED' AND p.age_category = 'CHILD') AS confirmed_children,
                  SUM(b.booking_status = 'PAYMENT_REVIEW') AS under_review
             FROM participant_attendance a
             JOIN participant p ON p.id = a.participant_id AND p.participant_status = 'ACTIVE'
             JOIN booking b ON b.id = p.booking_id AND b.booking_status IN ('CONFIRMED','PAYMENT_REVIEW')
            GROUP BY a.camp_date) x ON x.camp_date = c.camp_date;

CREATE OR REPLACE VIEW v_accommodation_demand AS
SELECT n.night_date, n.accommodation_type, n.pool_code,
       SUM(n.status = 'CONFIRMED') AS confirmed_nights,
       SUM(n.status = 'PAYMENT_REVIEW') AS under_review_nights
FROM participant_accommodation_night n
WHERE n.status IN ('CONFIRMED','PAYMENT_REVIEW')           -- PENDING (unpaid) excluded: A8
GROUP BY n.night_date, n.accommodation_type, n.pool_code;

CREATE OR REPLACE VIEW v_room_occupancy AS
SELECT r.id AS room_id, r.room_code, r.gender_policy, r.active, r.physical_capacity, r.bed_stock, r.mat_stock,
       cn.night_date,
       COALESCE(SUM(a.accommodation_type = 'BED'), 0) AS beds_allocated,
       COALESCE(SUM(a.accommodation_type = 'MAT'), 0) AS mats_allocated,
       r.bed_stock - COALESCE(SUM(a.accommodation_type = 'BED'), 0) AS beds_remaining,
       r.mat_stock - COALESCE(SUM(a.accommodation_type = 'MAT'), 0) AS mats_remaining
FROM room r
CROSS JOIN camp_night cn
LEFT JOIN room_allocation a ON a.room_id = r.id AND a.night_date = cn.night_date AND a.status = 'ACTIVE'
GROUP BY r.id, cn.night_date;

CREATE OR REPLACE VIEW v_unallocated_queue AS
SELECT n.id AS accommodation_night_id, n.night_date, n.accommodation_type, n.pool_code,
       p.id AS participant_id, p.full_name, p.gender, p.age_category, p.accommodation_preference,
       b.id AS booking_id, b.public_reference
FROM participant_accommodation_night n
JOIN participant p ON p.id = n.participant_id
JOIN booking b ON b.id = p.booking_id
LEFT JOIN room_allocation a ON a.active_accommodation_night_id = n.id
WHERE n.status = 'CONFIRMED' AND b.booking_status = 'CONFIRMED' AND a.id IS NULL;

CREATE OR REPLACE VIEW v_booking_financials AS
SELECT b.id AS booking_id, b.public_reference, b.booking_status, b.payment_status,
       s1.payable_total_paise AS original_payable_paise,
       b.payable_total_paise  AS current_payable_paise,
       COALESCE(pt.qty, 0) AS captured_paise,
       COALESCE(rf.qty, 0) AS refunded_paise,
       COALESCE(mc.qty, 0) AS collected_paise,
       b.gift_paise AS gift_paise,
       -- A cancelled booking keeps only the gift offering (never refunded, V13) and is never chased for money.
       CASE WHEN b.booking_status = 'CANCELLED'
            THEN LEAST(b.gift_paise, GREATEST(COALESCE(pt.qty, 0) + COALESCE(mc.qty, 0) - COALESCE(rf.qty, 0), 0))
            ELSE b.payable_total_paise END
         - (COALESCE(pt.qty, 0) + COALESCE(mc.qty, 0) - COALESCE(rf.qty, 0)) AS balance_paise   -- + collect, − refund
FROM booking b
JOIN booking_price_snapshot s1 ON s1.booking_id = b.id AND s1.revision_no = 1
LEFT JOIN (SELECT booking_id, SUM(amount_paise) AS qty FROM payment_transaction WHERE status = 'CAPTURED' GROUP BY booking_id) pt
       ON pt.booking_id = b.id
LEFT JOIN (SELECT booking_id, SUM(amount_paise) AS qty FROM refund_record WHERE status = 'PROCESSED' GROUP BY booking_id) rf
       ON rf.booking_id = b.id
LEFT JOIN (SELECT booking_id, SUM(amount_paise) AS qty FROM manual_collection GROUP BY booking_id) mc
       ON mc.booking_id = b.id
WHERE b.booking_status IN ('CONFIRMED','PAYMENT_REVIEW','CANCELLED');

CREATE OR REPLACE VIEW v_subsidy_summary AS
SELECT l.night_date, l.accommodation_type, COUNT(*) AS nights,
       SUM(l.gross_paise) AS gross_paise, SUM(l.subsidy_paise) AS subsidy_paise, SUM(l.net_paise) AS net_paise,
       SUM(l.subsidy_waived_paise) AS subsidy_waived_paise
FROM charge_line l
JOIN participant_charge c ON c.id = l.participant_charge_id
JOIN booking_price_snapshot s ON s.id = c.snapshot_id
JOIN booking b ON b.id = s.booking_id AND s.revision_no = b.current_price_revision
WHERE l.line_type = 'ACCOMMODATION' AND b.booking_status = 'CONFIRMED'
GROUP BY l.night_date, l.accommodation_type;

CREATE OR REPLACE VIEW v_integrity_exceptions AS
SELECT 'ENTITLEMENT_PARTICIPANT_MISMATCH' AS issue, 'participant_accommodation_night' AS entity_type,
       n.id AS entity_id, p.booking_id
  FROM participant_accommodation_night n JOIN participant p ON p.id = n.participant_id
 WHERE n.status <> 'CANCELLED'
   AND (p.participant_status <> 'ACTIVE' OR NOT (n.accommodation_type <=> p.accommodation_type)
        OR n.pool_code <> CASE p.accommodation_type WHEN 'BED' THEN 'FAMILY' ELSE p.mat_dormitory END)
UNION ALL
SELECT 'NIGHT_STATUS_BOOKING_MISMATCH', 'participant_accommodation_night', n.id, b.id
  FROM participant_accommodation_night n JOIN participant p ON p.id = n.participant_id JOIN booking b ON b.id = p.booking_id
 WHERE (n.status = 'CONFIRMED' AND b.booking_status <> 'CONFIRMED')
    OR (n.status = 'PAYMENT_REVIEW' AND b.booking_status <> 'PAYMENT_REVIEW')
    OR (n.status = 'PENDING' AND b.booking_status <> 'PENDING_PAYMENT')
UNION ALL
SELECT 'HOLD_ITEM_OTHER_BOOKING', 'accommodation_hold_item', i.id, h.booking_id
  FROM accommodation_hold_item i JOIN accommodation_hold h ON h.id = i.hold_id
  JOIN participant_accommodation_night n ON n.id = i.accommodation_night_id JOIN participant p ON p.id = n.participant_id
 WHERE p.booking_id <> h.booking_id
UNION ALL
SELECT 'ALLOCATION_ON_UNCONFIRMED_ENTITLEMENT', 'room_allocation', a.id, p.booking_id
  FROM room_allocation a JOIN participant_accommodation_night n ON n.id = a.accommodation_night_id
  JOIN participant p ON p.id = a.participant_id
 WHERE a.status = 'ACTIVE' AND n.status <> 'CONFIRMED'
UNION ALL
SELECT 'ALLOCATION_ROOM_MISMATCH', 'room_allocation', a.id, p.booking_id
  FROM room_allocation a JOIN room r ON r.id = a.room_id JOIN participant p ON p.id = a.participant_id
 WHERE a.status = 'ACTIVE' AND (r.gender_policy <> a.pool_code OR NOT r.active)
UNION ALL
SELECT 'ROOM_OVER_STOCK', 'room', o.room_id, NULL
  FROM (SELECT room_id, night_date, SUM(accommodation_type = 'BED') AS beds, SUM(accommodation_type = 'MAT') AS mats
          FROM room_allocation WHERE status = 'ACTIVE' GROUP BY room_id, night_date) o
  JOIN room r ON r.id = o.room_id
 WHERE o.beds > r.bed_stock OR o.mats > r.mat_stock OR o.beds + o.mats > r.physical_capacity;
