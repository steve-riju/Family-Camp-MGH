package com.family.camp.booking;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.family.camp.audit.AuditAction;
import com.family.camp.audit.AuditService;
import com.family.camp.booking.AdminBookingDtos.BookingDetail;
import com.family.camp.booking.AdminBookingDtos.BookingPage;
import com.family.camp.booking.AdminBookingDtos.BookingRow;
import com.family.camp.booking.AdminBookingDtos.Charge;
import com.family.camp.booking.AdminBookingDtos.ContactDetails;
import com.family.camp.booking.AdminBookingDtos.EmailStatus;
import com.family.camp.booking.AdminBookingDtos.Financials;
import com.family.camp.booking.AdminBookingDtos.HistoryEntry;
import com.family.camp.booking.AdminBookingDtos.NightDetail;
import com.family.camp.booking.AdminBookingDtos.ParticipantDetail;
import com.family.camp.booking.AdminBookingDtos.PaymentAttempt;
import com.family.camp.booking.AdminBookingDtos.PaymentTxn;
import com.family.camp.booking.AdminBookingDtos.ReviewCase;
import com.family.camp.booking.AdminBookingDtos.Totals;
import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;
import com.family.camp.common.validation.IndianMobile;
import com.family.camp.config.AppProperties;
import com.family.camp.payment.AdminPaymentReviewService;
import com.family.camp.payment.ManualCollectionService;

/**
 * Read side of admin booking management (docs/06 §4). Plain SQL over committed rows; nothing here changes a booking.
 * The only write is the audit row for a contact reveal.
 */
@Service
public class AdminBookingService {

    static final int MAX_PAGE_SIZE = 100;
    private static final Map<String, String> SORTS = Map.of(
            "created", "b.created_at", "reference", "b.public_reference", "payable", "b.payable_total_paise");

    /** List columns; correlated subqueries are fine at camp scale (hundreds of bookings). */
    static final String ROW_SELECT = """
            SELECT b.id, b.public_reference, b.booking_status, b.payment_status, b.primary_mobile, b.payable_total_paise,
                   b.created_at, b.confirmed_at, b.registration_total_paise, b.accommodation_gross_paise,
                   b.accommodation_subsidy_paise, b.subsidy_opt_out, b.accommodation_subsidy_waived_paise, b.gift_paise,
                   (SELECT COUNT(*) FROM participant p WHERE p.booking_id = b.id AND p.participant_status = 'ACTIVE') AS participants,
                   (SELECT COUNT(*) FROM participant p WHERE p.booking_id = b.id AND p.participant_status = 'ACTIVE'
                      AND p.age_category = 'ADULT') AS adults,
                   (SELECT COUNT(*) FROM participant_accommodation_night n JOIN participant p ON p.id = n.participant_id
                     WHERE p.booking_id = b.id AND n.status <> 'CANCELLED') AS nights,
                   (SELECT COALESCE(SUM(t.amount_paise), 0) FROM payment_transaction t
                     WHERE t.booking_id = b.id AND t.status = 'CAPTURED') AS paid,
                   EXISTS (SELECT 1 FROM payment_review_case r WHERE r.booking_id = b.id AND r.status = 'OPEN') AS open_review,
                   lp.full_name AS lead_name, lp.church_name AS lead_church, lp.place AS lead_place
              FROM booking b
              LEFT JOIN participant lp ON lp.id = (SELECT p.id FROM participant p WHERE p.booking_id = b.id
                                                    ORDER BY p.sort_order, p.id LIMIT 1)
            """;

    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final ZoneId zone;

    private final AdminPaymentReviewService reviews;
    private final ManualCollectionService collections;
    private final BookingChangeService changes;
    private final DuplicateService duplicates;

    public AdminBookingService(JdbcTemplate jdbc, AuditService audit, AppProperties props,
            AdminPaymentReviewService reviews, ManualCollectionService collections, BookingChangeService changes,
            DuplicateService duplicates) {
        this.changes = changes;
        this.duplicates = duplicates;
        this.jdbc = jdbc;
        this.reviews = reviews;
        this.collections = collections;
        this.audit = audit;
        this.zone = props.businessZone();
    }

    @Transactional(readOnly = true)
    public BookingPage search(BookingSearch search, int page, int size, String sort) {
        if (page < 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, ErrorCode.VALIDATION_ERROR.defaultMessage(),
                    Map.of("page", "Page must be 0 or more"));
        }
        int pageSize = Math.clamp(size, 1, MAX_PAGE_SIZE);
        BookingSearch.Where where = search.where(zone);
        Long total = jdbc.queryForObject("SELECT COUNT(*) FROM booking b" + where.sql(), Long.class, where.args());
        List<Object> args = new ArrayList<>(List.of(where.args()));
        args.add(pageSize);
        args.add((long) page * pageSize);
        List<BookingRow> rows = jdbc.query(ROW_SELECT + where.sql() + orderBy(sort) + " LIMIT ? OFFSET ?",
                (rs, i) -> row(rs), args.toArray());
        return new BookingPage(rows, total == null ? 0 : total, page, pageSize);
    }

    /** Rows for the export: same filter and order as the list, capped. */
    List<Map.Entry<Long, BookingRow>> exportRows(BookingSearch search, String sort, int cap) {
        BookingSearch.Where where = search.where(zone);
        List<Object> args = new ArrayList<>(List.of(where.args()));
        args.add(cap);
        return jdbc.query(ROW_SELECT + where.sql() + orderBy(sort) + " LIMIT ?",
                (rs, i) -> Map.entry(rs.getLong("id"), row(rs)), args.toArray());
    }

    static String orderBy(String sort) {
        String key = "created";
        String dir = "DESC";
        if (sort != null && !sort.isBlank()) {
            String[] parts = sort.split(",");
            key = parts[0].strip();
            dir = parts.length > 1 && parts[1].strip().equalsIgnoreCase("asc") ? "ASC" : "DESC";
        }
        String column = SORTS.get(key);
        if (column == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, ErrorCode.VALIDATION_ERROR.defaultMessage(),
                    Map.of("sort", "Unknown sort"));
        }
        return " ORDER BY " + column + " " + dir + ", b.id " + dir;
    }

    private BookingRow row(ResultSet rs) throws SQLException {
        int participants = rs.getInt("participants");
        int adults = rs.getInt("adults");
        return new BookingRow(rs.getString("public_reference"), rs.getString("booking_status"), rs.getString("payment_status"),
                IndianMobile.mask(rs.getString("primary_mobile")), rs.getString("lead_name"), rs.getString("lead_church"),
                rs.getString("lead_place"), participants, adults, participants - adults, rs.getInt("nights"),
                rs.getLong("payable_total_paise"), rs.getLong("paid"), rs.getBoolean("open_review"),
                ist(rs, "created_at"), ist(rs, "confirmed_at"), rs.getLong("registration_total_paise"),
                rs.getLong("accommodation_gross_paise") - rs.getLong("accommodation_subsidy_paise"),
                rs.getBoolean("subsidy_opt_out"), rs.getLong("accommodation_subsidy_waived_paise"), rs.getLong("gift_paise"));
    }

    @Transactional(readOnly = true)
    public BookingDetail detail(String reference) {
        Map<String, Object> b = booking(reference);
        long id = ((Number) b.get("id")).longValue();
        int revision = ((Number) b.get("current_price_revision")).intValue();

        Map<String, Object> fin = jdbc.queryForList(
                "SELECT captured_paise, collected_paise, refunded_paise, balance_paise FROM v_booking_financials WHERE booking_id = ?", id)
                .stream().findFirst().orElse(Map.of());

        return new BookingDetail(
                (String) b.get("public_reference"), (String) b.get("booking_status"), (String) b.get("payment_status"),
                IndianMobile.mask((String) b.get("primary_mobile")),
                b.get("additional_mobile") == null ? null : IndianMobile.mask((String) b.get("additional_mobile")),
                maskEmail((String) b.get("email")), (String) b.get("preferred_language"), (String) b.get("terms_version"),
                ist(b.get("terms_accepted_at")), ist(b.get("created_at")), ist(b.get("updated_at")),
                ist(b.get("confirmed_at")), ist(b.get("cancelled_at")), ((Number) b.get("version")).intValue(),
                totals(revision, b),
                new Financials(num(fin, "captured_paise"), num(fin, "collected_paise"), num(fin, "refunded_paise"),
                        num(fin, "balance_paise")),
                participants(id, revision), paymentAttempts(id), reviewCases(id), reviews.refunds(id), collections.list(id),
                emails(id), changes.modifications(id), duplicates.warningsFor(id), history(id));
    }

    /** Full contact details for one booking; every reveal is audited (docs/06 §4: masked by default). */
    @Transactional
    public ContactDetails revealContact(String reference) {
        Map<String, Object> b = booking(reference);
        audit.recordAdmin(AuditAction.CONTACT_REVEALED, "booking", b.get("public_reference"), null, null,
                Map.of("fields", "primaryMobile, additionalMobile, email"));
        return new ContactDetails((String) b.get("primary_mobile"), (String) b.get("additional_mobile"), (String) b.get("email"));
    }

    /** BRD §5.9: an admin can retry a failed or given-up email; the booking itself is never changed. */
    @Transactional
    public void retryEmail(String reference, long emailId) {
        long bookingId = ((Number) booking(reference).get("id")).longValue();
        List<String> status = jdbc.queryForList(
                "SELECT status FROM email_outbox WHERE id = ? AND booking_id = ? FOR UPDATE", String.class, emailId, bookingId);
        if (status.isEmpty()) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "Email not found");
        }
        if (!status.get(0).equals("FAILED") && !status.get(0).equals("DEAD")) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "Only a failed email can be retried.");
        }
        jdbc.update("""
                UPDATE email_outbox SET status = 'PENDING', attempt_count = 0, next_attempt_at = CURRENT_TIMESTAMP(3),
                       locked_until = NULL, last_error = NULL WHERE id = ?""", emailId);
        audit.recordAdminForBooking(bookingId, AuditAction.EMAIL_RETRIED, "email_outbox", emailId, null, Map.of("status", status.get(0)),
                Map.of("status", "PENDING"));
    }

    private Map<String, Object> booking(String reference) {
        String ref = reference == null ? "" : reference.strip().toUpperCase(java.util.Locale.ROOT);
        return jdbc.queryForList("SELECT * FROM booking WHERE public_reference = ?", ref).stream().findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Booking not found"));
    }

    private List<ParticipantDetail> participants(long bookingId, int revision) {
        Map<Long, List<LocalDate>> attendance = new LinkedHashMap<>();
        jdbc.query("""
                SELECT a.participant_id, a.camp_date FROM participant_attendance a JOIN participant p ON p.id = a.participant_id
                 WHERE p.booking_id = ? ORDER BY a.camp_date""",
                rs -> {
                    attendance.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(rs.getObject(2, LocalDate.class));
                }, bookingId);

        Map<Long, List<NightDetail>> nights = new LinkedHashMap<>();
        jdbc.query("""
                SELECT n.participant_id, n.night_date, n.accommodation_type, n.pool_code, n.status,
                       CONCAT(bl.name, ' / ', f.name, ' / ', r.room_code) AS room
                  FROM participant_accommodation_night n
                  JOIN participant p ON p.id = n.participant_id
                  LEFT JOIN room_allocation ra ON ra.active_accommodation_night_id = n.id
                  LEFT JOIN room r ON r.id = ra.room_id
                  LEFT JOIN floor f ON f.id = r.floor_id
                  LEFT JOIN building bl ON bl.id = f.building_id
                 WHERE p.booking_id = ? ORDER BY n.night_date""",
                rs -> {
                    nights.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(new NightDetail(
                            rs.getObject(2, LocalDate.class), rs.getString(3), rs.getString(4), rs.getString(5), rs.getString(6)));
                }, bookingId);

        Map<Long, Charge> charges = new LinkedHashMap<>();
        jdbc.query("""
                SELECT c.participant_id, c.registration_fee_paise, c.accommodation_gross_paise, c.accommodation_subsidy_paise,
                       c.accommodation_net_paise, c.participant_payable_paise, c.accommodation_subsidy_waived_paise
                  FROM participant_charge c JOIN booking_price_snapshot s ON s.id = c.snapshot_id
                 WHERE s.booking_id = ? AND s.revision_no = ?""",
                rs -> {
                    charges.put(rs.getLong(1), new Charge(rs.getLong(2), rs.getLong(3), rs.getLong(4), rs.getLong(5), rs.getLong(6),
                            rs.getLong(7)));
                }, bookingId, revision);

        return jdbc.query("""
                SELECT id, full_name, entered_age, age_category, gender, church_name, place, participant_status,
                       accommodation_type, mat_dormitory, accommodation_preference
                  FROM participant WHERE booking_id = ? ORDER BY sort_order, id""",
                (rs, i) -> {
                    long pid = rs.getLong("id");
                    return new ParticipantDetail(pid, rs.getString("full_name"), rs.getInt("entered_age"),
                            rs.getString("age_category"), rs.getString("gender"), rs.getString("church_name"),
                            rs.getString("place"), rs.getString("participant_status"),
                            attendance.getOrDefault(pid, List.of()), rs.getString("accommodation_type"),
                            rs.getString("mat_dormitory"), rs.getString("accommodation_preference"),
                            nights.getOrDefault(pid, List.of()), charges.get(pid));
                }, bookingId);
    }

    private List<PaymentAttempt> paymentAttempts(long bookingId) {
        Map<Long, List<PaymentTxn>> txns = new LinkedHashMap<>();
        jdbc.query("""
                SELECT payment_order_id, provider_payment_id, status, amount_paise, method, first_verified_via,
                       application_result, error_code, created_at
                  FROM payment_transaction WHERE booking_id = ? ORDER BY created_at, id""",
                rs -> {
                    txns.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(new PaymentTxn(rs.getString(2),
                            rs.getString(3), rs.getLong(4), rs.getString(5), rs.getString(6), rs.getString(7),
                            rs.getString(8), ist(rs, "created_at")));
                }, bookingId);
        return jdbc.query("""
                SELECT id, attempt_no, status, provider_order_id, amount_paise, created_at
                  FROM payment_order WHERE booking_id = ? ORDER BY attempt_no DESC""",
                (rs, i) -> new PaymentAttempt(rs.getInt("attempt_no"), rs.getString("status"),
                        rs.getString("provider_order_id"), rs.getLong("amount_paise"), ist(rs, "created_at"),
                        txns.getOrDefault(rs.getLong("id"), List.of())),
                bookingId);
    }

    private List<ReviewCase> reviewCases(long bookingId) {
        return jdbc.query("""
                SELECT id, reason, status, resolution, resolution_note, created_at, resolved_at
                  FROM payment_review_case WHERE booking_id = ? ORDER BY created_at DESC, id DESC""",
                (rs, i) -> new ReviewCase(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5), ist(rs, "created_at"), ist(rs, "resolved_at")),
                bookingId);
    }

    private List<EmailStatus> emails(long bookingId) {
        return jdbc.query("""
                SELECT id, template_code, status, attempt_count, last_error, created_at, sent_at
                  FROM email_outbox WHERE booking_id = ? ORDER BY created_at, id""",
                (rs, i) -> new EmailStatus(rs.getLong("id"), rs.getString("template_code"), rs.getString("status"),
                        rs.getInt("attempt_count"), rs.getString("last_error"), ist(rs, "created_at"), ist(rs, "sent_at")),
                bookingId);
    }

    /** Admin and system actions on this booking; contact reveals and exports are not booking changes. */
    private List<HistoryEntry> history(long bookingId) {
        return jdbc.query("""
                SELECT l.occurred_at, COALESCE(u.display_name, l.actor_type), l.action, l.reason
                  FROM audit_log l LEFT JOIN admin_user u ON u.id = l.admin_user_id
                 WHERE l.booking_id = ? ORDER BY l.occurred_at DESC, l.id DESC LIMIT 100""",
                (rs, i) -> new HistoryEntry(ist(rs, "occurred_at"), rs.getString(2), rs.getString(3), rs.getString(4)),
                bookingId);
    }

    static String maskEmail(String email) {
        if (email == null || email.isBlank()) {
            return null;
        }
        int at = email.indexOf('@');
        if (at <= 0) {
            return "•••";
        }
        String local = email.substring(0, at);
        return local.substring(0, Math.min(2, local.length())) + "•••" + email.substring(at);
    }

    private OffsetDateTime ist(ResultSet rs, String column) throws SQLException {
        return ist(rs.getObject(column, LocalDateTime.class));
    }

    private OffsetDateTime ist(Object value) {
        LocalDateTime t = switch (value) {
            case null -> null;
            case LocalDateTime l -> l;
            case java.sql.Timestamp ts -> ts.toLocalDateTime();
            default -> throw new IllegalStateException("Unexpected timestamp type " + value.getClass());
        };
        return t == null ? null : t.atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toOffsetDateTime();
    }

    private static Totals totals(int revision, Map<String, Object> b) {
        long registration = num(b, "registration_total_paise");
        long gross = num(b, "accommodation_gross_paise");
        long subsidy = num(b, "accommodation_subsidy_paise");
        long gift = num(b, "gift_paise");
        boolean optOut = b.get("subsidy_opt_out") instanceof Boolean flag ? flag : num(b, "subsidy_opt_out") == 1;
        return new Totals(revision, registration, gross, subsidy, num(b, "payable_total_paise"), optOut,
                num(b, "accommodation_subsidy_waived_paise"), gross - subsidy, gift, registration + gross - subsidy);
    }

    private static long num(Map<String, Object> row, String key) {
        Object v = row.get(key);
        return v == null ? 0 : ((Number) v).longValue();
    }

}
