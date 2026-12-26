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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.family.camp.audit.AuditAction;
import com.family.camp.audit.AuditService;
import com.family.camp.booking.Booking;
import com.family.camp.booking.DuplicateService;
import com.family.camp.booking.BookingModification;
import com.family.camp.booking.BookingPriceSnapshot;
import com.family.camp.booking.ChargeLine;
import com.family.camp.booking.Participant;
import com.family.camp.booking.ParticipantAccommodationNight;
import com.family.camp.booking.ParticipantAccommodationNightRepository;
import com.family.camp.booking.ParticipantCharge;
import com.family.camp.booking.PriceTotals;
import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;
import com.family.camp.common.persistence.RowLocks;
import com.family.camp.config.AppProperties;
import com.family.camp.inventory.HoldService;
import com.family.camp.inventory.HoldService.PoolNight;
import com.family.camp.inventory.InventoryPool;
import com.family.camp.inventory.InventoryPoolRepository;
import com.family.camp.notification.AdminNotification;
import com.family.camp.notification.AdminNotificationRepository;
import com.family.camp.notification.EmailOutbox;
import com.family.camp.notification.NotificationService;
import com.family.camp.payment.AdminPaymentReviewDtos.BookingSummary;
import com.family.camp.payment.AdminPaymentReviewDtos.Money;
import com.family.camp.payment.AdminPaymentReviewDtos.NightNeed;
import com.family.camp.payment.AdminPaymentReviewDtos.PaymentInfo;
import com.family.camp.payment.AdminPaymentReviewDtos.Refund;
import com.family.camp.payment.AdminPaymentReviewDtos.RefundInput;
import com.family.camp.payment.AdminPaymentReviewDtos.ResolveRequest;
import com.family.camp.payment.AdminPaymentReviewDtos.ReviewDetail;
import com.family.camp.payment.AdminPaymentReviewDtos.ReviewPage;
import com.family.camp.payment.AdminPaymentReviewDtos.ReviewRow;
import com.family.camp.payment.PaymentReviewCase.Reason;
import com.family.camp.payment.PaymentReviewCase.Resolution;
import com.family.camp.security.CurrentAdmin;

import jakarta.persistence.EntityManager;

/**
 * Payment review queue (docs/17 §7.5, D10, A9/A9b, B3, B4). Admin resolutions never initiate a refund in
 * Razorpay (refunds are executed outside and recorded here) and never overbook: accommodation is provided only
 * if every needed night/type/pool still has a free place, checked under pool locks.
 */
@Service
public class AdminPaymentReviewService {

    static final int MAX_PAGE_SIZE = 100;
    private static final Duration CLOCK_SKEW = Duration.ofMinutes(5);

    private final JdbcTemplate jdbc;
    private final EntityManager em;
    private final RowLocks locks;
    private final HoldService holdService;
    private final InventoryPoolRepository pools;
    private final ParticipantAccommodationNightRepository nights;
    private final AdminNotificationRepository notificationRepo;
    private final NotificationService notifications;
    private final DuplicateService duplicates;
    private final AuditService audit;
    private final Clock clock;
    private final ZoneId zone;
    private final TransactionTemplate tx;

    public AdminPaymentReviewService(JdbcTemplate jdbc, EntityManager em, RowLocks locks, HoldService holdService,
            InventoryPoolRepository pools, ParticipantAccommodationNightRepository nights,
            AdminNotificationRepository notificationRepo, NotificationService notifications, AuditService audit,
            Clock clock, AppProperties props, PlatformTransactionManager txManager, DuplicateService duplicates) {
        this.duplicates = duplicates;
        this.jdbc = jdbc;
        this.em = em;
        this.locks = locks;
        this.holdService = holdService;
        this.pools = pools;
        this.nights = nights;
        this.notificationRepo = notificationRepo;
        this.notifications = notifications;
        this.audit = audit;
        this.clock = clock;
        this.zone = props.businessZone();
        this.tx = new TransactionTemplate(txManager);
    }

    // ------------------------------------------------------------------ queue

    @Transactional(readOnly = true)
    public ReviewPage list(String status, String reason, int page, int size) {
        int p = Math.max(page, 0);
        int s = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        List<Object> args = new ArrayList<>();
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        String st = status == null || status.isBlank() ? "OPEN" : status.trim().toUpperCase();
        if (!st.equals("ALL")) {
            parse(PaymentReviewCase.Status.class, st, "status");
            where.append(" AND c.status = ?");
            args.add(st);
        }
        if (reason != null && !reason.isBlank()) {
            where.append(" AND c.reason = ?");
            args.add(parse(Reason.class, reason.trim().toUpperCase(), "reason").name());
        }
        long total = jdbc.queryForObject("SELECT COUNT(*) FROM payment_review_case c" + where, Long.class, args.toArray());
        long open = jdbc.queryForObject("SELECT COUNT(*) FROM payment_review_case WHERE status = 'OPEN'", Long.class);
        // Open cases oldest first (work the queue in order); resolved ones newest first.
        String order = st.equals("OPEN") ? " ORDER BY c.created_at, c.id" : " ORDER BY c.status = 'OPEN' DESC, COALESCE(c.resolved_at, c.created_at) DESC, c.id DESC";
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(s);
        pageArgs.add((long) p * s);
        List<ReviewRow> rows = jdbc.query("""
                SELECT c.id, c.reason, c.status, c.resolution, b.public_reference, b.booking_status,
                       (SELECT pa.full_name FROM participant pa WHERE pa.booking_id = b.id ORDER BY pa.sort_order, pa.id LIMIT 1) AS lead_name,
                       t.amount_paise, t.currency, t.provider_payment_id, c.created_at, c.resolved_at
                  FROM payment_review_case c
                  JOIN booking b ON b.id = c.booking_id
                  LEFT JOIN payment_transaction t ON t.id = c.payment_transaction_id""" + where + order + " LIMIT ? OFFSET ?",
                (rs, i) -> new ReviewRow(rs.getLong("id"), rs.getString("reason"), rs.getString("status"),
                        rs.getString("resolution"), rs.getString("public_reference"), rs.getString("booking_status"),
                        rs.getString("lead_name"), rs.getLong("amount_paise"), rs.getString("currency"),
                        rs.getString("provider_payment_id"), ist(rs, "created_at"), ist(rs, "resolved_at")),
                pageArgs.toArray());
        return new ReviewPage(rows, total, p, s, open);
    }

    @Transactional(readOnly = true)
    public ReviewDetail detail(long caseId) {
        PaymentReviewCase c = em.find(PaymentReviewCase.class, caseId);
        if (c == null) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        Booking b = em.find(Booking.class, c.getBookingId());
        PaymentTransaction t = c.getPaymentTransactionId() == null ? null
                : em.find(PaymentTransaction.class, c.getPaymentTransactionId());
        PaymentOrder o = t == null ? null : em.find(PaymentOrder.class, t.getPaymentOrderId());

        List<ParticipantAccommodationNight> reviewNights = isLate(c)
                ? nights.findByBookingAndStatus(b.getId(), ParticipantAccommodationNight.Status.PAYMENT_REVIEW)
                : List.of();
        List<NightNeed> needs = needs(reviewNights);
        boolean available = !needs.isEmpty() && needs.stream().allMatch(NightNeed::sufficient);
        long accommodationNet = b.getAccommodationGrossPaise() - b.getAccommodationSubsidyPaise();

        String resolvedBy = c.getResolvedBy() == null ? null : jdbc.queryForList(
                "SELECT display_name FROM admin_user WHERE id = ?", String.class, c.getResolvedBy()).stream()
                .findFirst().orElse(null);
        Map<String, Object> lead = jdbc.queryForMap("""
                SELECT (SELECT full_name FROM participant WHERE booking_id = ? ORDER BY sort_order, id LIMIT 1) AS lead_name,
                       (SELECT COUNT(*) FROM participant WHERE booking_id = ? AND participant_status = 'ACTIVE') AS people""",
                b.getId(), b.getId());

        return new ReviewDetail(c.getId(), c.getReason().name(), c.getStatus().name(),
                c.getResolution() == null ? null : c.getResolution().name(), c.getResolutionNote(), resolvedBy,
                ist(c.getCreatedAt()), ist(c.getResolvedAt()), c.getVersion(),
                new BookingSummary(b.getPublicReference(), b.getBookingStatus().name(), b.getPaymentStatus().name(),
                        (String) lead.get("lead_name"), ((Number) lead.get("people")).intValue(), b.getPayableTotalPaise(),
                        ist(b.getCreatedAt()), ist(b.getConfirmedAt())),
                t == null ? null : new PaymentInfo(t.getProviderPaymentId(), o.getProviderOrderId(), t.getStatus().name(),
                        t.getAmountPaise(), t.getCurrency(), t.getMethod(),
                        t.getFirstVerifiedVia() == null ? null : t.getFirstVerifiedVia().name(),
                        t.getApplicationResult() == null ? null : t.getApplicationResult().name(),
                        o.getAmountPaise(), o.getCurrency(), ist(t.getCapturedAt())),
                needs, available, accommodationNet, t == null ? 0 : t.getAmountPaise(),
                allowed(c, b).stream().map(Enum::name).toList(), refunds(b.getId()), money(b.getId()));
    }

    // ------------------------------------------------------------------ resolve

    /**
     * Resolves one OPEN case. Lapsed holds on the needed pools are expired first in their own short
     * transactions (as checkout does), then everything else runs in one transaction:
     * booking → review case → participants → inventory_pool (ids ascending).
     */
    public ReviewDetail resolve(long caseId, ResolveRequest req) {
        Resolution resolution = parse(Resolution.class, req.resolution().trim().toUpperCase(), "resolution");
        Long bookingId = jdbc.queryForList("SELECT booking_id FROM payment_review_case WHERE id = ?", Long.class, caseId)
                .stream().findFirst().orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        if (resolution == Resolution.ACCOMMODATION_PROVIDED) {
            Map<PoolNight, Long> poolIds = holdService.poolIds();
            holdService.expireLapsedBlocking(nights.findByBookingAndStatus(bookingId,
                    ParticipantAccommodationNight.Status.PAYMENT_REVIEW).stream()
                    .map(n -> poolIds.get(PoolNight.of(n))).filter(Objects::nonNull).collect(Collectors.toSet()));
        }
        tx.executeWithoutResult(s -> resolveLocked(bookingId, caseId, resolution, req));
        return detail(caseId);
    }

    private void resolveLocked(Long bookingId, long caseId, Resolution resolution, ResolveRequest req) {
        Long adminId = CurrentAdmin.require().id();
        Instant now = clock.instant();
        Booking booking = locks.lock(Booking.class, bookingId);
        PaymentReviewCase c = locks.lock(PaymentReviewCase.class, caseId);
        if (c.getVersion() != req.version()) {
            throw new BusinessException(ErrorCode.CONCURRENT_MODIFICATION);
        }
        if (!c.isOpen()) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "This review case is already resolved.");
        }
        if (!allowed(c, booking).contains(resolution)) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION,
                    "This resolution is not allowed for this case.");
        }
        boolean refundAllowed = resolution == Resolution.REFUND_RECORDED
                || resolution == Resolution.CONFIRMED_WITHOUT_ACCOMMODATION;
        if (resolution == Resolution.REFUND_RECORDED && req.refund() == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, null, Map.of("refund", "is required"));
        }
        if (!refundAllowed && req.refund() != null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, null, Map.of("refund", "is not allowed for this resolution"));
        }
        PaymentTransaction txn = c.getPaymentTransactionId() == null ? null
                : em.find(PaymentTransaction.class, c.getPaymentTransactionId());
        String note = req.note().trim();

        Map<String, Object> before = new LinkedHashMap<>();
        before.put("caseStatus", c.getStatus().name());
        before.put("bookingStatus", booking.getBookingStatus().name());
        before.put("paymentStatus", booking.getPaymentStatus().name());
        before.put("payablePaise", booking.getPayableTotalPaise());
        Map<String, Object> after = new LinkedHashMap<>();

        List<ParticipantAccommodationNight> reviewNights = nights.findByBookingAndStatus(bookingId,
                ParticipantAccommodationNight.Status.PAYMENT_REVIEW);
        RefundRecord refund = null;
        switch (resolution) {
            case ACCOMMODATION_PROVIDED -> {
                if (reviewNights.isEmpty() || !holdService.reservePaid(reviewNights)) {
                    throw new BusinessException(ErrorCode.INVENTORY_UNAVAILABLE,
                            "The accommodation is no longer available for every night. Choose another resolution.");
                }
                reviewNights.forEach(n -> n.resolveReview(ParticipantAccommodationNight.Status.CONFIRMED));
                booking.confirm(now);
                after.put("nightsConfirmed", reviewNights.size());
                queueConfirmationEmails(booking, txn);
            }
            case CONFIRMED_WITHOUT_ACCOMMODATION -> {
                reviewNights.forEach(n -> n.resolveReview(ParticipantAccommodationNight.Status.CANCELLED));
                BookingModification mod = dropAccommodation(booking, reviewNights, note, req.refund(), adminId);
                booking.confirm(now);
                after.put("nightsCancelled", reviewNights.size());
                after.put("bookingModificationId", mod.getId());
                after.put("differencePaise", mod.getRevisedPayablePaise() - mod.getPreviousPayablePaise());
                if (req.refund() != null) {
                    refund = recordRefund(booking, txn, mod.getId(), c.getId(), req.refund(),
                            mod.getPreviousPayablePaise() - mod.getRevisedPayablePaise(), note, adminId, now);
                    if (refund.getStatus() == RefundRecord.Status.PROCESSED) {
                        mod.settle(adminId, now, "Refund recorded as processed");
                    }
                }
                queueConfirmationEmails(booking, txn);
            }
            case REFUND_RECORDED -> {
                long cap = txn == null ? 0 : txn.getAmountPaise();
                if (isLate(c) && booking.getBookingStatus() == Booking.Status.PAYMENT_REVIEW) {
                    // The family chose a refund instead of attending without accommodation: cancel the booking.
                    reviewNights.forEach(n -> n.resolveReview(ParticipantAccommodationNight.Status.CANCELLED));
                    booking.cancel(now);
                    after.put("nightsCancelled", reviewNights.size());
                    // V13: the gift offering is never refunded, even when the booking is cancelled.
                    cap = Math.max(0, cap - booking.getGiftPaise());
                }
                refund = recordRefund(booking, txn, null, c.getId(), req.refund(), cap, note, adminId, now);
            }
            case NO_ACTION_REQUIRED -> {
                // Recorded decision only; any money difference stays visible in the booking balance.
            }
            default -> throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION);
        }
        c.resolve(resolution, note, adminId, now);
        em.flush();
        if (refund != null) {
            refreshPaymentStatus(booking);
            after.put("refundId", refund.getId());
            after.put("refundPaise", refund.getAmountPaise());
            after.put("refundStatus", refund.getStatus().name());
        }
        resolveNotifications(c, adminId, now);
        after.put("caseStatus", c.getStatus().name());
        after.put("resolution", resolution.name());
        after.put("bookingStatus", booking.getBookingStatus().name());
        after.put("paymentStatus", booking.getPaymentStatus().name());
        after.put("payablePaise", booking.getPayableTotalPaise());
        audit.recordAdminForBooking(booking.getId(), AuditAction.PAYMENT_REVIEW_RESOLVED, "payment_review_case", c.getId(), note, before, after);
        em.flush();
    }

    /** Server-side rules for which resolutions a case may take now (V1: no alternative offers or reinstatement). */
    List<Resolution> allowed(PaymentReviewCase c, Booking b) {
        if (!c.isOpen()) {
            return List.of();
        }
        if (isLate(c) && b.getBookingStatus() == Booking.Status.PAYMENT_REVIEW) {
            return List.of(Resolution.ACCOMMODATION_PROVIDED, Resolution.CONFIRMED_WITHOUT_ACCOMMODATION,
                    Resolution.REFUND_RECORDED);
        }
        return c.getPaymentTransactionId() == null ? List.of(Resolution.NO_ACTION_REQUIRED)
                : List.of(Resolution.REFUND_RECORDED, Resolution.NO_ACTION_REQUIRED);
    }

    private static boolean isLate(PaymentReviewCase c) {
        return c.getReason() == Reason.LATE_PAYMENT_NO_INVENTORY;
    }

    /**
     * Writes price revision n+1 with the accommodation removed and a PAYMENT_REVIEW_RESOLUTION modification
     * (D9: the difference is recorded for manual settlement, never refunded automatically).
     */
    private BookingModification dropAccommodation(Booking booking, List<ParticipantAccommodationNight> cancelled,
            String note, RefundInput refund, Long adminId) {
        int previousRevision = booking.getCurrentPriceRevision();
        long previousPayable = booking.getPayableTotalPaise();
        BookingPriceSnapshot current = em.createQuery(
                "select s from BookingPriceSnapshot s where s.bookingId = :b and s.revisionNo = :r", BookingPriceSnapshot.class)
                .setParameter("b", booking.getId()).setParameter("r", previousRevision).getSingleResult();
        List<ParticipantCharge> charges = em.createQuery(
                "select c from ParticipantCharge c where c.snapshot = :s order by c.id", ParticipantCharge.class)
                .setParameter("s", current).getResultList();
        Map<Long, List<ChargeLine>> registrationLines = charges.isEmpty() ? Map.of() : em.createQuery("""
                select l from ChargeLine l where l.participantCharge in :c and l.lineType = :t order by l.id""", ChargeLine.class)
                .setParameter("c", charges).setParameter("t", ChargeLine.LineType.REGISTRATION).getResultList().stream()
                .collect(Collectors.groupingBy(l -> l.getParticipantCharge().getId(), TreeMap::new, Collectors.toList()));

        long registration = booking.getRegistrationTotalPaise();
        BookingPriceSnapshot revised = BookingPriceSnapshot.revision(booking.getId(), previousRevision + 1,
                current.getPricingVersionId(), new PriceTotals(registration, 0, 0, false, 0, booking.getGiftPaise()), adminId);
        em.persist(revised);
        for (ParticipantCharge old : charges) {
            ParticipantCharge charge = new ParticipantCharge(revised, old.getParticipantId(), old.getEnteredAge(),
                    old.getAgeCategory(), null, 0, old.getRegistrationFeePaise(), 0, 0, 0);
            em.persist(charge);
            for (ChargeLine line : registrationLines.getOrDefault(old.getId(), List.of())) {
                em.persist(new ChargeLine(charge, ChargeLine.LineType.REGISTRATION, null, null, line.getGrossPaise(),
                        line.getSubsidyPaise(), 0));
            }
        }
        Set<Long> participantIds = cancelled.stream().map(ParticipantAccommodationNight::getParticipantId)
                .collect(Collectors.toSet());
        locks.lockAll(Participant.class, participantIds).forEach(Participant::dropAccommodation);
        // Accommodation could not be provided: its amount (including any waived subsidy) drops; the gift stays.
        booking.applyRevision(previousRevision + 1, new PriceTotals(registration, 0, 0, false, 0, booking.getGiftPaise()));

        long difference = booking.getPayableTotalPaise() - previousPayable; // <= 0
        BookingModification.SettlementStatus settlement = difference == 0 ? BookingModification.SettlementStatus.NOT_REQUIRED
                : BookingModification.SettlementStatus.PENDING_REFUND;
        if (difference == 0 && refund != null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, null, Map.of("refund", "nothing to refund"));
        }
        BookingModification mod = new BookingModification(booking.getId(),
                BookingModification.Type.PAYMENT_REVIEW_RESOLUTION, note, previousRevision, previousRevision + 1,
                previousPayable, booking.getPayableTotalPaise(), settlement, adminId);
        em.persist(mod);
        em.flush();
        return mod;
    }

    /** Records (never initiates) a refund. The amount is capped by the case and by the money still held. */
    private RefundRecord recordRefund(Booking booking, PaymentTransaction txn, Long modificationId, Long caseId,
            RefundInput in, long caseCap, String note, Long adminId, Instant now) {
        RefundRecord.Method method = parse(RefundRecord.Method.class, in.method().trim().toUpperCase(), "refund.method");
        RefundRecord.Status status = parse(RefundRecord.Status.class, in.status().trim().toUpperCase(), "refund.status");
        if (status != RefundRecord.Status.PENDING && status != RefundRecord.Status.PROCESSED) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, null, Map.of("refund.status", "must be PENDING or PROCESSED"));
        }
        long amount = in.amountPaise();
        boolean exact = modificationId != null && caseId != null;
        if (exact ? amount != caseCap : amount > caseCap) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, null, Map.of("refund.amountPaise",
                    exact ? "must equal the difference of " + caseCap + " paise"
                            : modificationId != null ? "must not exceed the " + caseCap + " paise still to refund for this change"
                                    : "must not exceed the payment amount of " + caseCap + " paise"));
        }
        long held = moneyHeld(booking.getId());
        if (amount > held) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, null,
                    Map.of("refund.amountPaise", "exceeds the money still held for this booking"));
        }
        Instant processedAt = null;
        if (status == RefundRecord.Status.PROCESSED) {
            processedAt = pastInstant(in.processedAt(), "refund.processedAt");
        }
        RefundRecord refund = new RefundRecord(booking.getId(), txn == null ? null : txn.getId(), modificationId, caseId,
                amount, method, blankToNull(in.reference()), status, note, processedAt, adminId);
        em.persist(refund);
        em.flush();
        audit.recordAdminForBooking(booking.getId(), AuditAction.REFUND_RECORDED, "refund_record", refund.getId(), note, null, refundAudit(refund));
        return refund;
    }

    // ------------------------------------------------------------------ refunds

    /** Marks a PENDING refund as executed (outside the app). Settles a linked modification. */
    public Refund markRefundProcessed(long refundId, AdminPaymentReviewDtos.MarkRefundProcessedRequest req) {
        Long bookingId = jdbc.queryForList("SELECT booking_id FROM refund_record WHERE id = ?", Long.class, refundId)
                .stream().findFirst().orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        return tx.execute(s -> {
            Long adminId = CurrentAdmin.require().id();
            Instant now = clock.instant();
            Booking booking = locks.lock(Booking.class, bookingId);
            RefundRecord r = locks.lock(RefundRecord.class, refundId);
            if (r.getVersion() != req.version()) {
                throw new BusinessException(ErrorCode.CONCURRENT_MODIFICATION);
            }
            if (!r.isPending()) {
                throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "Only a pending refund can be marked processed.");
            }
            Map<String, Object> before = refundAudit(r);
            r.markProcessed(blankToNull(req.reference()), pastInstant(req.processedAt(), "processedAt"));
            em.flush();
            if (r.getBookingModificationId() != null) {
                settleIfRefunded(em.find(BookingModification.class, r.getBookingModificationId()), adminId, now);
            }
            refreshPaymentStatus(booking);
            audit.recordAdminForBooking(booking.getId(), AuditAction.REFUND_PROCESSED, "refund_record", r.getId(), req.reason().trim(), before,
                    refundAudit(r));
            em.flush();
            return toView(r);
        });
    }

    /**
     * D9: a refund (recorded, never initiated) against a recorded difference. Several partial refunds are allowed up
     * to the difference; the difference is settled once refunds covering it are marked processed.
     */
    public Refund recordModificationRefund(String reference, AdminPaymentReviewDtos.ModificationRefundRequest req) {
        Long bookingId = jdbc.queryForList("SELECT id FROM booking WHERE public_reference = ?", Long.class,
                reference == null ? "" : reference.strip().toUpperCase(java.util.Locale.ROOT)).stream().findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        return tx.execute(s -> {
            Long adminId = CurrentAdmin.require().id();
            Instant now = clock.instant();
            Booking booking = locks.lock(Booking.class, bookingId);
            BookingModification mod = em.find(BookingModification.class, req.modificationId());
            if (mod == null || !mod.getBookingId().equals(bookingId)) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, null, Map.of("modificationId", "not a change of this booking"));
            }
            locks.lock(BookingModification.class, mod.getId());
            if (mod.getSettlementStatus() != BookingModification.SettlementStatus.PENDING_REFUND) {
                throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "This change has nothing left to refund.");
            }
            long outstanding = mod.getPreviousPayablePaise() - mod.getRevisedPayablePaise() - refundedFor(mod.getId(), false);
            RefundRecord refund = recordRefund(booking, null, mod.getId(), null, req.refund(), outstanding,
                    req.reason().trim(), adminId, now);
            settleIfRefunded(mod, adminId, now);
            refreshPaymentStatus(booking);
            return toView(refund);
        });
    }

    private void settleIfRefunded(BookingModification mod, Long adminId, Instant now) {
        if (mod.getSettlementStatus() == BookingModification.SettlementStatus.PENDING_REFUND
                && refundedFor(mod.getId(), true) >= mod.getPreviousPayablePaise() - mod.getRevisedPayablePaise()) {
            mod.settle(adminId, now, "Refunded in full");
            em.flush();
        }
    }

    private long refundedFor(long modificationId, boolean processedOnly) {
        Long v = jdbc.queryForObject("SELECT COALESCE(SUM(amount_paise), 0) FROM refund_record WHERE booking_modification_id = ? "
                + (processedOnly ? "AND status = 'PROCESSED'" : "AND status IN ('PENDING','PROCESSED')"), Long.class, modificationId);
        return v == null ? 0 : v;
    }

    @Transactional(readOnly = true)
    public List<Refund> refunds(long bookingId) {
        return jdbc.query("""
                SELECT id, payment_review_case_id, amount_paise, refund_method, external_reference, status, reason,
                       processed_at, created_at, version
                  FROM refund_record WHERE booking_id = ? ORDER BY created_at, id""",
                (rs, i) -> new Refund(rs.getLong("id"), (Long) rs.getObject("payment_review_case_id", Long.class),
                        rs.getLong("amount_paise"), rs.getString("refund_method"), rs.getString("external_reference"),
                        rs.getString("status"), rs.getString("reason"), ist(rs, "processed_at"), ist(rs, "created_at"),
                        rs.getInt("version")),
                bookingId);
    }

    private Refund toView(RefundRecord r) {
        return new Refund(r.getId(), r.getPaymentReviewCaseId(), r.getAmountPaise(), r.getRefundMethod().name(),
                r.getExternalReference(), r.getStatus().name(), r.getReason(), ist(r.getProcessedAt()),
                ist(r.getCreatedAt()), r.getVersion());
    }

    private static Map<String, Object> refundAudit(RefundRecord r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("amountPaise", r.getAmountPaise());
        m.put("method", r.getRefundMethod().name());
        m.put("reference", r.getExternalReference());
        m.put("status", r.getStatus().name());
        m.put("processedAt", r.getProcessedAt() == null ? null : r.getProcessedAt().toString());
        m.put("reviewCaseId", r.getPaymentReviewCaseId());
        m.put("bookingModificationId", r.getBookingModificationId());
        return m;
    }

    // ------------------------------------------------------------------ helpers

    /** Captured + manually collected − refunds already recorded (pending or processed). */
    private long moneyHeld(long bookingId) {
        Long v = jdbc.queryForObject("""
                SELECT COALESCE((SELECT SUM(amount_paise) FROM payment_transaction WHERE booking_id = ? AND status = 'CAPTURED'), 0)
                     + COALESCE((SELECT SUM(amount_paise) FROM manual_collection WHERE booking_id = ?), 0)
                     - COALESCE((SELECT SUM(amount_paise) FROM refund_record WHERE booking_id = ? AND status IN ('PENDING','PROCESSED')), 0)""",
                Long.class, bookingId, bookingId, bookingId);
        return v == null ? 0 : v;
    }

    /**
     * Payment status after a processed refund: REFUNDED once nothing is retained; PARTIALLY_REFUNDED when less
     * than the original price is retained. A refund of an extra (duplicate) payment leaves PAID unchanged.
     */
    private void refreshPaymentStatus(Booking booking) {
        if (booking.getBookingStatus() == Booking.Status.PENDING_PAYMENT) {
            return;
        }
        Map<String, Object> f = jdbc.queryForMap("""
                SELECT original_payable_paise, captured_paise, collected_paise, refunded_paise
                  FROM v_booking_financials WHERE booking_id = ?""", booking.getId());
        long refunded = num(f, "refunded_paise");
        if (refunded == 0) {
            return;
        }
        long retained = num(f, "captured_paise") + num(f, "collected_paise") - refunded;
        if (retained <= 0) {
            booking.markRefunded(true);
        } else if (retained < num(f, "original_payable_paise")) {
            booking.markRefunded(false);
        }
        em.flush();
    }

    private Money money(long bookingId) {
        return jdbc.queryForList("""
                SELECT captured_paise, collected_paise, refunded_paise, balance_paise
                  FROM v_booking_financials WHERE booking_id = ?""", bookingId).stream().findFirst()
                .map(f -> new Money(num(f, "captured_paise"), num(f, "collected_paise"), num(f, "refunded_paise"),
                        num(f, "balance_paise")))
                .orElse(new Money(0, 0, 0, 0));
    }

    private List<NightNeed> needs(List<ParticipantAccommodationNight> reviewNights) {
        if (reviewNights.isEmpty()) {
            return List.of();
        }
        Map<PoolNight, Long> poolIds = holdService.poolIds();
        Map<PoolNight, Integer> needed = new TreeMap<>(Comparator.comparing(PoolNight::night)
                .thenComparing(PoolNight::type).thenComparing(PoolNight::pool));
        reviewNights.forEach(n -> needed.merge(PoolNight.of(n), 1, Integer::sum));
        Map<Long, InventoryPool> byId = pools.findAllById(needed.keySet().stream().map(poolIds::get)
                .filter(Objects::nonNull).toList()).stream().collect(Collectors.toMap(InventoryPool::getId, p -> p));
        List<NightNeed> out = new ArrayList<>();
        needed.forEach((k, qty) -> {
            InventoryPool pool = byId.get(poolIds.get(k));
            int free = pool == null ? 0 : Math.max(pool.computedAvailable(), 0);
            out.add(new NightNeed(k.night(), k.type().name(), k.pool().name(), qty, free, free >= qty));
        });
        return out;
    }

    private void resolveNotifications(PaymentReviewCase c, Long adminId, Instant now) {
        if (c.getPaymentTransactionId() == null) {
            return;
        }
        notificationRepo.findByRelatedEntityTypeAndRelatedEntityIdAndStatusNot("payment_transaction",
                c.getPaymentTransactionId().toString(), AdminNotification.Status.RESOLVED)
                .forEach(n -> n.resolve(adminId, now));
    }

    private void queueConfirmationEmails(Booking booking, PaymentTransaction txn) {
        em.flush();
        duplicates.notifyIfSuspected(booking.getId(), booking.getPublicReference()); // D6
        notifications.queueEmail(booking.getId(), EmailOutbox.Template.BOOKING_CONFIRMATION, booking.getEmail(),
                "BOOKING_CONFIRMATION:booking:" + booking.getId());
        if (txn != null) {
            notifications.queueEmail(booking.getId(), EmailOutbox.Template.PAYMENT_RECEIPT, booking.getEmail(),
                    "PAYMENT_RECEIPT:txn:" + txn.getId());
        }
    }

    private Instant pastInstant(LocalDateTime local, String field) {
        if (local == null) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, null, Map.of(field, "is required"));
        }
        Instant at = local.atZone(zone).toInstant();
        if (at.isAfter(clock.instant().plus(CLOCK_SKEW))) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, null, Map.of(field, "must not be in the future"));
        }
        return at;
    }

    static <E extends Enum<E>> E parse(Class<E> type, String value, String field) {
        try {
            return Enum.valueOf(type, value);
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, null, Map.of(field, "is not a valid value"));
        }
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private static long num(Map<String, Object> row, String key) {
        Object v = row.get(key);
        return v == null ? 0 : ((Number) v).longValue();
    }

    private OffsetDateTime ist(ResultSet rs, String column) throws SQLException {
        LocalDateTime t = rs.getObject(column, LocalDateTime.class);
        return t == null ? null : t.atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toOffsetDateTime();
    }

    private OffsetDateTime ist(Instant t) {
        return t == null ? null : t.atZone(zone).toOffsetDateTime();
    }
}
