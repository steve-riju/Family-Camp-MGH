package com.family.camp.dashboard;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.family.camp.config.AppProperties;
import com.family.camp.dashboard.DashboardDtos.AttendanceDay;
import com.family.camp.dashboard.DashboardDtos.DashboardSummary;
import com.family.camp.dashboard.DashboardDtos.Exceptions;
import com.family.camp.dashboard.DashboardDtos.Money;
import com.family.camp.dashboard.DashboardDtos.Payments;
import com.family.camp.dashboard.DashboardDtos.PoolNight;
import com.family.camp.dashboard.DashboardDtos.RecentNotification;
import com.family.camp.dashboard.DashboardDtos.Registrations;

/**
 * Backend aggregates for the admin dashboard (docs/03 §7: "All figures must come from backend aggregates").
 * Reads the reporting views from R__reporting_views where one exists so dashboard and reports reconcile
 * (docs/12 §5). One read-only transaction gives InnoDB a single consistent snapshot for every query.
 */
@Service
public class DashboardService {

    /** An unpaid checkout older than this is reported as stale (it can no longer hold inventory). */
    static final int STALE_UNPAID_MINUTES = 30;
    private static final int RECENT_NOTIFICATIONS = 6;

    private final JdbcTemplate jdbc;
    private final Clock clock;
    private final ZoneId zone;

    public DashboardService(JdbcTemplate jdbc, Clock clock, AppProperties props) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.zone = props.businessZone();
    }

    @Transactional(readOnly = true)
    public DashboardSummary summary() {
        return new DashboardSummary(OffsetDateTime.now(clock).atZoneSameInstant(zone).toOffsetDateTime(),
                registrations(), attendance(), accommodation(), money(), payments(), exceptions(), recentNotifications());
    }

    private Registrations registrations() {
        Map<String, Object> b = jdbc.queryForMap("""
                SELECT COALESCE(SUM(booking_status = 'CONFIRMED'), 0)       AS confirmed,
                       COALESCE(SUM(booking_status = 'PAYMENT_REVIEW'), 0)  AS review,
                       COALESCE(SUM(booking_status = 'CANCELLED'), 0)       AS cancelled,
                       COALESCE(SUM(booking_status = 'PENDING_PAYMENT'), 0) AS unpaid
                  FROM booking""");
        Map<String, Object> p = jdbc.queryForMap("""
                SELECT COUNT(*) AS total,
                       COALESCE(SUM(p.age_category = 'ADULT'), 0) AS adults,
                       COALESCE(SUM(p.age_category = 'CHILD'), 0) AS children
                  FROM participant p
                  JOIN booking b ON b.id = p.booking_id
                 WHERE p.participant_status = 'ACTIVE' AND b.booking_status IN ('CONFIRMED','PAYMENT_REVIEW')""");
        long confirmed = num(b, "confirmed");
        long review = num(b, "review");
        return new Registrations(confirmed + review, confirmed, review, num(b, "cancelled"),
                num(p, "total"), num(p, "adults"), num(p, "children"), num(b, "unpaid"));
    }

    private List<AttendanceDay> attendance() {
        return jdbc.query("""
                SELECT camp_date, confirmed_participants, confirmed_adults, confirmed_children, paid_under_review_participants
                  FROM v_attendance_by_date ORDER BY camp_date""",
                (rs, i) -> new AttendanceDay(rs.getObject(1, LocalDate.class), rs.getLong(2), rs.getLong(3),
                        rs.getLong(4), rs.getLong(5)));
    }

    private List<PoolNight> accommodation() {
        return jdbc.query("""
                SELECT s.night_date, s.accommodation_type, s.pool_code, s.total_quantity, s.held_quantity,
                       s.paid_unallocated_quantity, s.allocated_quantity, s.available_quantity,
                       COALESCE(d.confirmed_nights, 0), COALESCE(d.under_review_nights, 0), r.is_consistent
                  FROM v_inventory_status s
                  JOIN v_inventory_reconciliation r ON r.pool_id = s.pool_id
                  LEFT JOIN v_accommodation_demand d ON d.night_date = s.night_date
                       AND d.accommodation_type = s.accommodation_type AND d.pool_code = s.pool_code
                 ORDER BY s.night_date, s.accommodation_type, s.pool_code""",
                (rs, i) -> new PoolNight(rs.getObject(1, LocalDate.class), rs.getString(2), rs.getString(3),
                        rs.getInt(4), rs.getInt(5), rs.getInt(6), rs.getInt(7), rs.getInt(8),
                        rs.getLong(9), rs.getLong(10), rs.getBoolean(11)));
    }

    /** A booking whose payment was received (unpaid bookings never reach these states; A8). */
    public static final String PAID_BOOKING = "booking_status IN ('CONFIRMED','PAYMENT_REVIEW','CANCELLED')"
            + " AND payment_status IN ('PAID','PARTIALLY_REFUNDED','REFUNDED')";

    private Money money() {
        Map<String, Object> c = jdbc.queryForMap("""
                SELECT COALESCE(SUM(registration_total_paise), 0)    AS registration,
                       COALESCE(SUM(accommodation_gross_paise), 0)   AS gross,
                       COALESCE(SUM(accommodation_subsidy_paise), 0) AS subsidy,
                       COALESCE(SUM(payable_total_paise), 0)         AS payable,
                       COALESCE(SUM(subsidy_opt_out), 0)             AS opted_out,
                       COALESCE(SUM(accommodation_subsidy_waived_paise), 0) AS waived
                  FROM booking WHERE booking_status = 'CONFIRMED'""");
        long gifts = scalar("SELECT COALESCE(SUM(gift_paise), 0) FROM booking WHERE " + PAID_BOOKING);
        long verified = scalar("SELECT COALESCE(SUM(amount_paise), 0) FROM payment_transaction WHERE status = 'CAPTURED'");
        long manual = scalar("SELECT COALESCE(SUM(amount_paise), 0) FROM manual_collection");
        long refunded = scalar("SELECT COALESCE(SUM(amount_paise), 0) FROM refund_record WHERE status = 'PROCESSED'");
        Map<String, Object> standalone = jdbc.queryForMap("""
                SELECT COUNT(*) AS n, COALESCE(SUM(amount_paise - refunded_paise), 0) AS net
                  FROM gift_offering WHERE status = 'PAID'""");
        long refundPending = scalar("SELECT COALESCE(SUM(amount_paise), 0) FROM refund_record WHERE status = 'PENDING'");
        return new Money(num(c, "registration"), num(c, "gross"), num(c, "subsidy"), num(c, "payable"),
                verified, manual, refunded, refundPending, verified + manual - refunded, num(c, "opted_out"),
                num(c, "waived"), gifts, num(standalone, "n"), num(standalone, "net"));
    }

    private Payments payments() {
        Map<String, Object> t = jdbc.queryForMap("""
                SELECT COALESCE(SUM(status = 'CAPTURED'), 0) AS captured,
                       COALESCE(SUM(status = 'FAILED'), 0) AS failed,
                       COALESCE(SUM(status IN ('CREATED','AUTHORIZED')), 0) AS in_progress
                  FROM payment_transaction""");
        return new Payments(num(t, "captured"), num(t, "failed"), num(t, "in_progress"));
    }

    private Exceptions exceptions() {
        LocalDateTime staleBefore = LocalDateTime.now(clock.withZone(ZoneOffset.UTC)).minusMinutes(STALE_UNPAID_MINUTES);
        Map<String, Object> n = jdbc.queryForMap("""
                SELECT COUNT(*) AS open, COALESCE(SUM(severity = 'CRITICAL'), 0) AS critical
                  FROM admin_notification WHERE status <> 'RESOLVED'""");
        Map<String, Object> e = jdbc.queryForMap("""
                SELECT COALESCE(SUM(status IN ('FAILED','DEAD')), 0) AS failed,
                       COALESCE(SUM(status IN ('PENDING','SENDING')), 0) AS queued
                  FROM email_outbox""");
        return new Exceptions(
                scalar("SELECT COUNT(*) FROM payment_review_case WHERE status = 'OPEN'"),
                num(n, "open"),
                num(n, "critical"),
                scalar("SELECT COUNT(*) FROM booking WHERE booking_status = 'PENDING_PAYMENT' AND created_at < ?", staleBefore),
                scalar("SELECT COUNT(*) FROM payment_webhook_event WHERE processing_status = 'FAILED'"),
                num(e, "failed"),
                num(e, "queued"),
                scalar("SELECT COUNT(*) FROM v_inventory_reconciliation WHERE NOT is_consistent"),
                scalar("SELECT COUNT(*) FROM v_integrity_exceptions"),
                scalar("SELECT COUNT(*) FROM refund_record WHERE status = 'PENDING'"));
    }

    private List<RecentNotification> recentNotifications() {
        return jdbc.query("""
                SELECT n.id, n.notification_type, n.severity, n.title, n.status, b.public_reference, n.created_at
                  FROM admin_notification n
                  LEFT JOIN booking b ON b.id = n.booking_id
                 WHERE n.status <> 'RESOLVED'
                 ORDER BY (n.severity = 'CRITICAL') DESC, n.created_at DESC, n.id DESC
                 LIMIT ?""",
                (rs, i) -> new RecentNotification(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), utc(rs, 7)),
                RECENT_NOTIFICATIONS);
    }

    private OffsetDateTime utc(ResultSet rs, int column) throws SQLException {
        LocalDateTime t = rs.getObject(column, LocalDateTime.class);
        return t == null ? null : t.atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toOffsetDateTime();
    }

    private long scalar(String sql, Object... args) {
        Long v = jdbc.queryForObject(sql, Long.class, args);
        return v == null ? 0 : v;
    }

    private static long num(Map<String, Object> row, String key) {
        Object v = row.get(key);
        return v == null ? 0 : ((Number) v).longValue();
    }
}
