package com.family.camp.payment;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.family.camp.audit.AuditAction;
import com.family.camp.audit.AuditService;
import com.family.camp.booking.Booking;
import com.family.camp.booking.BookingModification;
import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;
import com.family.camp.common.persistence.RowLocks;
import com.family.camp.config.AppProperties;
import com.family.camp.payment.AdminPaymentReviewDtos.ManualCollectionRequest;
import com.family.camp.payment.AdminPaymentReviewDtos.ManualCollectionView;
import com.family.camp.security.CurrentAdmin;

import jakarta.persistence.EntityManager;

/**
 * A12: money collected outside Razorpay checkout (cash, UPI, bank transfer, payment link), recorded against a
 * paid booking. Insert-only and audited; it never touches payment_order or payment_transaction. It counts in
 * v_booking_financials (collected_paise / balance_paise), the dashboard and the booking export.
 */
@Service
public class ManualCollectionService {

    private static final Duration CLOCK_SKEW = Duration.ofMinutes(5);

    private final JdbcTemplate jdbc;
    private final EntityManager em;
    private final RowLocks locks;
    private final AuditService audit;
    private final Clock clock;
    private final ZoneId zone;

    public ManualCollectionService(JdbcTemplate jdbc, EntityManager em, RowLocks locks, AuditService audit, Clock clock,
            AppProperties props) {
        this.jdbc = jdbc;
        this.em = em;
        this.locks = locks;
        this.audit = audit;
        this.clock = clock;
        this.zone = props.businessZone();
    }

    @Transactional
    public ManualCollectionView record(String reference, ManualCollectionRequest req) {
        Long adminId = CurrentAdmin.require().id();
        Long bookingId = jdbc.queryForList("SELECT id FROM booking WHERE public_reference = ?", Long.class, reference)
                .stream().findFirst().orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        Booking booking = locks.lock(Booking.class, bookingId);
        if (booking.getBookingStatus() != Booking.Status.CONFIRMED
                && booking.getBookingStatus() != Booking.Status.PAYMENT_REVIEW) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION,
                    "Manual collections can be recorded only for paid bookings.");
        }
        ManualCollection.Method method = AdminPaymentReviewService.parse(ManualCollection.Method.class,
                req.method().trim().toUpperCase(), "method");
        Instant receivedAt = req.receivedAt().atZone(zone).toInstant();
        if (receivedAt.isAfter(clock.instant().plus(CLOCK_SKEW))) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, null, Map.of("receivedAt", "must not be in the future"));
        }
        String ref = req.reference() == null || req.reference().isBlank() ? null : req.reference().trim();
        BookingModification mod = null;
        if (req.modificationId() != null) {
            mod = pendingModification(bookingId, req.modificationId(), BookingModification.SettlementStatus.PENDING_COLLECTION);
            long outstanding = mod.getRevisedPayablePaise() - mod.getPreviousPayablePaise() - collectedFor(mod.getId());
            if (req.amountPaise() > outstanding) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, null,
                        Map.of("amountPaise", "must not exceed the " + outstanding + " paise still to collect for this change"));
            }
        }
        ManualCollection mc = new ManualCollection(bookingId, mod == null ? null : mod.getId(), req.amountPaise(), method, ref,
                receivedAt, req.note().trim(), adminId, null);
        em.persist(mc);
        em.flush();
        if (mod != null && collectedFor(mod.getId()) >= mod.getRevisedPayablePaise() - mod.getPreviousPayablePaise()) {
            mod.settle(adminId, clock.instant(), "Collected in full");
            em.flush();
        }
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("bookingReference", booking.getPublicReference());
        after.put("amountPaise", mc.getAmountPaise());
        after.put("method", method.name());
        after.put("reference", ref);
        after.put("receivedAt", receivedAt.toString());
        after.put("bookingModificationId", mod == null ? null : mod.getId());
        audit.recordAdminForBooking(bookingId, AuditAction.MANUAL_COLLECTION_RECORDED, "manual_collection", mc.getId(), mc.getNote(), null, after);
        return list(bookingId).stream().filter(v -> v.id() == mc.getId()).findFirst().orElseThrow();
    }

    private BookingModification pendingModification(long bookingId, long modificationId,
            BookingModification.SettlementStatus expected) {
        BookingModification mod = em.find(BookingModification.class, modificationId);
        if (mod == null || mod.getBookingId() != bookingId) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, null, Map.of("modificationId", "not a change of this booking"));
        }
        locks.lock(BookingModification.class, modificationId);
        if (mod.getSettlementStatus() != expected) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "This change has nothing left to collect.");
        }
        return mod;
    }

    private long collectedFor(long modificationId) {
        Long v = jdbc.queryForObject("SELECT COALESCE(SUM(amount_paise), 0) FROM manual_collection WHERE booking_modification_id = ?",
                Long.class, modificationId);
        return v == null ? 0 : v;
    }

    @Transactional(readOnly = true)
    public List<ManualCollectionView> list(long bookingId) {
        return jdbc.query("""
                SELECT m.id, m.amount_paise, m.collection_method, m.external_reference, m.received_at, m.note,
                       a.display_name, m.created_at
                  FROM manual_collection m JOIN admin_user a ON a.id = m.recorded_by
                 WHERE m.booking_id = ? ORDER BY m.received_at, m.id""",
                (rs, i) -> new ManualCollectionView(rs.getLong("id"), rs.getLong("amount_paise"),
                        rs.getString("collection_method"), rs.getString("external_reference"), ist(rs, "received_at"),
                        rs.getString("note"), rs.getString("display_name"), ist(rs, "created_at")),
                bookingId);
    }

    private OffsetDateTime ist(ResultSet rs, String column) throws SQLException {
        LocalDateTime t = rs.getObject(column, LocalDateTime.class);
        return t == null ? null : t.atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toOffsetDateTime();
    }
}
