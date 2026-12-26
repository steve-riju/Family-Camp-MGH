package com.family.camp.support;

import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Committed-data helpers for checkout/payment tests (family_camp_test only). Flows that commit several short
 * transactions cannot run inside a rolled-back test transaction, so tests snapshot the seeded state and
 * {@link #restore()} it afterwards.
 */
public class BookingDbSupport {

    private static final List<String> BOOKING_TABLES = List.of("gift_offering_refund", "duplicate_dismissal", "room_allocation", "refund_record", "manual_collection",
            "booking_modification", "email_outbox", "admin_notification",
            "payment_review_case", "payment_reconciliation_log", "payment_webhook_event", "payment_transaction",
            "payment_order", "accommodation_hold_item", "accommodation_hold", "charge_line", "participant_charge",
            "booking_price_snapshot", "participant_accommodation_night", "participant_attendance", "participant",
            "idempotency_record", "booking", "gift_offering_payment", "gift_offering");

    private final JdbcTemplate jdbc;
    private final Map<String, Object> settings;
    private final List<Map<String, Object>> pricing;
    private final List<Map<String, Object>> pools;

    public BookingDbSupport(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
        Integer bookings = jdbc.queryForObject("SELECT COUNT(*) FROM booking", Integer.class);
        if (bookings != null && bookings > 0) {
            throw new IllegalStateException("family_camp_test already has bookings; refusing to run committed-data tests");
        }
        this.settings = jdbc.queryForMap("SELECT registration_opens_at, terms_version, registration_mode, mode_reason FROM camp_settings");
        this.pricing = jdbc.queryForList("SELECT id, status, locked_at, locked_by FROM pricing_version");
        this.pools = jdbc.queryForList("SELECT id, total_quantity FROM inventory_pool");
    }

    /** Window started in the past, prices published, terms version set. */
    public void openRegistration() {
        jdbc.update("UPDATE camp_settings SET registration_opens_at = '2026-01-01 00:00:00', terms_version = 'TEST-1'");
        jdbc.update("UPDATE pricing_version SET status = 'LOCKED', locked_at = UTC_TIMESTAMP(3) "
                + "WHERE id = (SELECT id FROM (SELECT MAX(id) id FROM pricing_version) x)");
    }

    public void closeRegistration() {
        jdbc.update("UPDATE camp_settings SET registration_mode = 'PAUSED', mode_reason = 'test'");
    }

    public void setPoolTotals(int total) {
        jdbc.update("UPDATE inventory_pool SET total_quantity = ?", total);
    }

    public void setPoolTotal(String night, String type, String pool, int total) {
        jdbc.update("UPDATE inventory_pool SET total_quantity = ? WHERE night_date = ? AND accommodation_type = ? AND pool_code = ?",
                total, night, type, pool);
    }

    /** [held, paidUnallocated, available] for one pool. */
    public int[] pool(String night, String type, String pool) {
        Map<String, Object> row = jdbc.queryForMap("SELECT held_quantity, paid_unallocated_quantity, available_quantity "
                + "FROM inventory_pool WHERE night_date = ? AND accommodation_type = ? AND pool_code = ?", night, type, pool);
        return new int[] { ((Number) row.get("held_quantity")).intValue(),
                ((Number) row.get("paid_unallocated_quantity")).intValue(), ((Number) row.get("available_quantity")).intValue() };
    }

    /** Moves every active hold 10 minutes into the past (so it is lapsed). */
    public void ageHolds() {
        jdbc.update("UPDATE accommodation_hold SET created_at = UTC_TIMESTAMP(3) - INTERVAL 10 MINUTE, "
                + "expires_at = UTC_TIMESTAMP(3) - INTERVAL 5 MINUTE WHERE status = 'ACTIVE'");
    }

    public void ageOrders() {
        jdbc.update("UPDATE payment_order SET created_at = UTC_TIMESTAMP(3) - INTERVAL 20 MINUTE");
    }

    public int count(String sql, Object... args) {
        Integer n = jdbc.queryForObject(sql, Integer.class, args);
        return n == null ? 0 : n;
    }

    public String string(String sql, Object... args) {
        return jdbc.queryForObject(sql, String.class, args);
    }

    public JdbcTemplate jdbc() {
        return jdbc;
    }

    public void restore() {
        BOOKING_TABLES.forEach(t -> jdbc.update("DELETE FROM " + t));
        jdbc.update("DELETE FROM security_event WHERE event_type IN ('WEBHOOK_SIGNATURE_INVALID','LOOKUP_MATCH','LOOKUP_NO_MATCH','LOOKUP_RATE_LIMITED')");
        jdbc.update("UPDATE camp_settings SET registration_opens_at = ?, terms_version = ?, registration_mode = ?, mode_reason = ?",
                settings.get("registration_opens_at"), settings.get("terms_version"), settings.get("registration_mode"),
                settings.get("mode_reason"));
        for (Map<String, Object> p : pricing) {
            jdbc.update("UPDATE pricing_version SET status = ?, locked_at = ?, locked_by = ? WHERE id = ?",
                    p.get("status"), p.get("locked_at"), p.get("locked_by"), p.get("id"));
        }
        for (Map<String, Object> p : pools) {
            jdbc.update("UPDATE inventory_pool SET held_quantity = 0, paid_unallocated_quantity = 0, allocated_quantity = 0, "
                    + "total_quantity = ? WHERE id = ?", p.get("total_quantity"), p.get("id"));
        }
    }
}
