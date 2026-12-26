package com.family.camp.gift;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.family.camp.audit.AuditAction;
import com.family.camp.audit.AuditService;
import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;
import com.family.camp.common.persistence.RowLocks;
import com.family.camp.config.AppProperties;
import com.family.camp.gift.GiftOfferingDtos.Detail;
import com.family.camp.gift.GiftOfferingDtos.EmailRow;
import com.family.camp.gift.GiftOfferingDtos.Page;
import com.family.camp.gift.GiftOfferingDtos.PaymentRow;
import com.family.camp.gift.GiftOfferingDtos.RefundRequest;
import com.family.camp.gift.GiftOfferingDtos.RefundRow;
import com.family.camp.gift.GiftOfferingDtos.Row;
import com.family.camp.gift.GiftOfferingDtos.Summary;
import com.family.camp.security.CurrentAdmin;

import jakarta.persistence.EntityManager;

/** Admin list, detail and recorded refunds for standalone gift offerings (V14). ROLE_ADMIN only. */
@Service
public class AdminGiftOfferingService {

    /** Display status shared by list, filter, detail and report. */
    public static final String DISPLAY_STATUS = """
            CASE WHEN g.status = 'PAID' AND g.refund_status = 'REFUNDED' THEN 'REFUNDED'
                 WHEN g.status = 'PAID' AND g.refund_status = 'PARTIALLY_REFUNDED' THEN 'PARTIALLY_REFUNDED'
                 WHEN g.status = 'PAID' THEN 'SUCCESSFUL'
                 WHEN g.status IN ('CREATING','PENDING') THEN 'PENDING'
                 WHEN g.status IN ('FAILED','CREATION_FAILED') THEN 'FAILED'
                 ELSE 'NOT_COMPLETED' END""";
    private static final List<String> STATUSES = List.of("SUCCESSFUL", "PENDING", "FAILED", "NOT_COMPLETED", "REFUNDED",
            "PARTIALLY_REFUNDED");
    private static final Map<String, String> SORTS = Map.of("receipt", "g.receipt_number", "name", "g.contributor_name",
            "amount", "g.amount_paise", "status", "display_status", "date", "COALESCE(g.paid_at, g.created_at)");

    private final JdbcTemplate jdbc;
    private final GiftOfferingRepository offerings;
    private final GiftOfferingPaymentRepository payments;
    private final GiftOfferingRefundRepository refunds;
    private final AuditService audit;
    private final RowLocks locks;
    private final EntityManager em;
    private final ZoneId zone;
    private final Clock clock;

    public AdminGiftOfferingService(JdbcTemplate jdbc, GiftOfferingRepository offerings,
            GiftOfferingPaymentRepository payments, GiftOfferingRefundRepository refunds, AuditService audit,
            RowLocks locks, EntityManager em, AppProperties props, Clock clock) {
        this.jdbc = jdbc;
        this.offerings = offerings;
        this.payments = payments;
        this.refunds = refunds;
        this.audit = audit;
        this.locks = locks;
        this.em = em;
        this.zone = props.businessZone();
        this.clock = clock;
    }

    /** IST calendar date of the offering: verified payment time, else creation time. */
    public String istDate(String alias) {
        return "DATE(CONVERT_TZ(COALESCE(" + alias + ".paid_at, " + alias + ".created_at), '+00:00', '" + offset() + "'))";
    }

    @Transactional(readOnly = true)
    public Page list(String q, String status, LocalDate from, LocalDate to, String sort, String direction, int page,
            int size) {
        int p = Math.max(page, 0);
        int s = Math.min(Math.max(size, 1), 100);
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        List<Object> args = new ArrayList<>();
        if (q != null && !q.isBlank()) {
            String like = "%" + q.strip().replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
            String digits = q.replaceAll("\\D", "");
            where.append(" AND (g.receipt_number LIKE ? OR g.contributor_name LIKE ? OR g.contributor_email LIKE ?"
                    + " OR g.provider_payment_id LIKE ?");
            args.addAll(List.of(like, like, like, like));
            if (digits.length() >= 3) {
                where.append(" OR g.contributor_mobile LIKE ?");
                args.add("%" + digits + "%");
            }
            where.append(')');
        }
        if (status != null && !status.isBlank()) {
            String st = status.strip().toUpperCase(Locale.ROOT);
            if (!STATUSES.contains(st)) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, ErrorCode.VALIDATION_ERROR.defaultMessage(),
                        Map.of("status", "is not a known status"));
            }
            where.append(" AND (").append(DISPLAY_STATUS).append(") = ?");
            args.add(st);
        }
        if (from != null && to != null && from.isAfter(to)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, ErrorCode.VALIDATION_ERROR.defaultMessage(),
                    Map.of("to", "must not be before the start date"));
        }
        if (from != null) {
            where.append(" AND ").append(istDate("g")).append(" >= ?");
            args.add(from);
        }
        if (to != null) {
            where.append(" AND ").append(istDate("g")).append(" <= ?");
            args.add(to);
        }
        String order = SORTS.getOrDefault(sort == null ? "date" : sort.toLowerCase(Locale.ROOT), SORTS.get("date"));
        String dir = "asc".equalsIgnoreCase(direction) ? "ASC" : "DESC";
        Map<String, Object> totals = jdbc.queryForMap("""
                SELECT COUNT(*) n, COALESCE(SUM(g.status = 'PAID'), 0) paid,
                       COALESCE(SUM(CASE WHEN g.status = 'PAID' THEN g.amount_paise END), 0) collected,
                       COALESCE(SUM(g.refunded_paise), 0) refunded
                  FROM gift_offering g""" + where, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(s);
        pageArgs.add(p * s);
        List<Row> rows = jdbc.query("SELECT g.id, g.receipt_number, g.contributor_name, g.contributor_email,"
                + " g.contributor_mobile, g.amount_paise, g.refunded_paise, (" + DISPLAY_STATUS + ") display_status,"
                + " g.provider_payment_id, g.paid_at, g.created_at FROM gift_offering g" + where
                + " ORDER BY " + order + " " + dir + ", g.id " + dir + " LIMIT ? OFFSET ?",
                (rs, i) -> new Row(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getLong(6), rs.getLong(7), rs.getString(8), rs.getString(9), ist(rs, 10), ist(rs, 11)),
                pageArgs.toArray());
        long collected = num(totals.get("collected"));
        long refunded = num(totals.get("refunded"));
        return new Page(rows, p, s, num(totals.get("n")),
                new Summary(num(totals.get("paid")), collected, refunded, collected - refunded));
    }

    @Transactional(readOnly = true)
    public Detail detail(long id) {
        GiftOffering g = offerings.findById(id)
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Gift offering not found"));
        List<PaymentRow> paymentRows = payments.findByGiftOfferingIdOrderByIdAsc(id).stream()
                .map(p -> new PaymentRow(p.getProviderPaymentId(), p.getStatus().name(), p.getAmountPaise(),
                        p.getCurrency(), p.getMethod(), p.getFirstVerifiedVia().name(), p.isSignatureVerified(),
                        p.getApplicationResult() == null ? null : p.getApplicationResult().name(), p.getErrorCode(),
                        p.getErrorDescription(), ist(p.getCapturedAt()), ist(p.getFailedAt()), ist(p.getCreatedAt())))
                .toList();
        List<RefundRow> refundRows = jdbc.query("""
                SELECT r.id, r.amount_paise, r.refund_method, r.external_reference, r.reason, u.display_name, r.created_at
                  FROM gift_offering_refund r JOIN admin_user u ON u.id = r.recorded_by
                 WHERE r.gift_offering_id = ? ORDER BY r.id""",
                (rs, i) -> new RefundRow(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getString(6), ist(rs, 7)), id);
        List<EmailRow> emails = jdbc.query("""
                SELECT status, attempt_count, last_error, created_at, sent_at FROM email_outbox
                 WHERE gift_offering_id = ? ORDER BY id""",
                (rs, i) -> new EmailRow(rs.getString(1), rs.getInt(2), rs.getString(3), ist(rs, 4), ist(rs, 5)), id);
        return new Detail(g.getId(), g.getReceiptNumber(), g.getContributorName(), g.getContributorEmail(),
                g.getContributorMobile(), g.getAmountPaise(), g.getCurrency(),
                GiftOfferingService.publicStatus(g).name(), g.getStatus().name(), g.getRefundStatus().name(),
                g.getRefundedPaise(), g.refundableRemainder(), g.getProviderOrderId(), g.getProviderPaymentId(),
                g.getPaymentMethod(), g.getVerifiedVia() == null ? null : g.getVerifiedVia().name(), ist(g.getPaidAt()),
                ist(g.getCreatedAt()), ist(g.getUpdatedAt()), g.getVersion(), paymentRows, refundRows, emails);
    }

    /** Records a refund already paid outside the app; full or partial, never more than what is left. Audited. */
    @Transactional
    public Detail recordRefund(long id, RefundRequest req) {
        if (offerings.findById(id).isEmpty()) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "Gift offering not found");
        }
        GiftOffering g = locks.lock(GiftOffering.class, id);
        if (g.getVersion() != req.version()) {
            throw new BusinessException(ErrorCode.CONCURRENT_MODIFICATION);
        }
        if (g.getStatus() != GiftOffering.Status.PAID) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "Only a successful offering can be refunded.");
        }
        long amount = req.amountPaise();
        if (amount <= 0 || amount > g.refundableRemainder()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, ErrorCode.VALIDATION_ERROR.defaultMessage(),
                    Map.of("amountPaise", amount <= 0 ? "must be greater than zero"
                            : "must not be more than the amount not yet refunded"));
        }
        String reason = req.reason().strip();
        if (reason.isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, ErrorCode.VALIDATION_ERROR.defaultMessage(),
                    Map.of("reason", "is required"));
        }
        String reference = req.externalReference() == null || req.externalReference().isBlank() ? null
                : req.externalReference().strip();
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("refundedPaise", g.getRefundedPaise());
        before.put("refundStatus", g.getRefundStatus().name());
        GiftOfferingRefund refund = new GiftOfferingRefund(g.getId(), amount, req.method(), reference, reason,
                CurrentAdmin.require().id());
        em.persist(refund);
        g.addRefund(amount);
        em.flush();
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("refundedPaise", g.getRefundedPaise());
        after.put("refundStatus", g.getRefundStatus().name());
        after.put("refundAmountPaise", amount);
        after.put("method", req.method().name());
        after.put("receiptNumber", g.getReceiptNumber());
        audit.recordAdmin(AuditAction.GIFT_OFFERING_REFUND_RECORDED, "gift_offering", g.getId(), reason, before, after);
        em.flush();
        em.clear();
        return detail(id);
    }

    private OffsetDateTime ist(java.time.Instant at) {
        return at == null ? null : at.atZone(zone).toOffsetDateTime();
    }

    private OffsetDateTime ist(ResultSet rs, int col) throws SQLException {
        Timestamp ts = rs.getTimestamp(col);
        return ts == null ? null : ts.toInstant().atZone(zone).toOffsetDateTime();
    }

    private String offset() {
        String o = zone.getRules().getOffset(clock.instant()).getId();
        return "Z".equals(o) ? "+00:00" : o;
    }

    private static long num(Object o) {
        return o == null ? 0 : ((Number) o).longValue();
    }
}
