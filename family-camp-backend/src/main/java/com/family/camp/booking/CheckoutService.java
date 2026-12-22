package com.family.camp.booking;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Collectors;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.family.camp.booking.PublicBookingDtos.BookingDetails;
import com.family.camp.booking.PublicBookingDtos.CheckoutView;
import com.family.camp.booking.PublicBookingDtos.RazorpayCheckout;
import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;
import com.family.camp.common.persistence.RowLocks;
import com.family.camp.common.validation.IndianMobile;
import com.family.camp.config.AppProperties;
import com.family.camp.inventory.AccommodationHold;
import com.family.camp.inventory.AccommodationHoldRepository;
import com.family.camp.inventory.HoldService;
import com.family.camp.inventory.HoldService.PoolNight;
import com.family.camp.payment.PaymentOrder;
import com.family.camp.payment.PaymentOrderRepository;
import com.family.camp.payment.RazorpayGateway;
import com.family.camp.payment.RazorpayGateway.PaymentProviderException;
import com.family.camp.settings.CampSettingsService;

import jakarta.persistence.EntityManager;
import tools.jackson.databind.ObjectMapper;

/**
 * Booking creation and payment attempts (docs/10 §3.4, docs/17 §7.4). Each database step is one short
 * transaction; the Razorpay call happens between transactions, never inside one (L4).
 */
@Service
public class CheckoutService {

    static final String IDEMPOTENCY_SCOPE = "BOOKING_CREATE";
    private static final Duration IDEMPOTENCY_TTL = Duration.ofDays(2);

    private final QuoteService quotes;
    private final CampSettingsService settings;
    private final HoldService holdService;
    private final BookingRepository bookings;
    private final IdempotencyRecordRepository idempotency;
    private final ParticipantAccommodationNightRepository nights;
    private final PaymentOrderRepository orders;
    private final AccommodationHoldRepository holds;
    private final BookingReferenceGenerator references;
    private final RowLocks locks;
    private final RazorpayGateway gateway;
    private final EntityManager em;
    private final Clock clock;
    private final ObjectMapper json;
    private final TransactionTemplate tx;
    private final TransactionTemplate readTx;
    private final String razorpayKeyId;
    private final ZoneId zone;

    public CheckoutService(QuoteService quotes, CampSettingsService settings, HoldService holdService,
            BookingRepository bookings, IdempotencyRecordRepository idempotency,
            ParticipantAccommodationNightRepository nights, PaymentOrderRepository orders,
            AccommodationHoldRepository holds, BookingReferenceGenerator references, RowLocks locks,
            RazorpayGateway gateway, EntityManager em, Clock clock, ObjectMapper json, AppProperties props,
            PlatformTransactionManager txManager) {
        this.quotes = quotes;
        this.settings = settings;
        this.holdService = holdService;
        this.bookings = bookings;
        this.idempotency = idempotency;
        this.nights = nights;
        this.orders = orders;
        this.holds = holds;
        this.references = references;
        this.locks = locks;
        this.gateway = gateway;
        this.em = em;
        this.clock = clock;
        this.json = json;
        this.tx = new TransactionTemplate(txManager);
        this.readTx = new TransactionTemplate(txManager);
        this.readTx.setReadOnly(true);
        this.razorpayKeyId = props.razorpay().keyId();
        this.zone = props.businessZone();
    }

    /** Result of a committed booking/attempt transaction that still needs its Razorpay order. */
    private record Attempt(Long bookingId, String reference, Long orderId, String receipt, long amount, Long holdId) {
    }

    // ---------------------------------------------------------------- create

    public CheckoutView create(BookingDetails req, String idempotencyKey) {
        String key = requireIdempotencyKey(idempotencyKey);
        if (!Boolean.TRUE.equals(req.termsAccepted())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, ErrorCode.VALIDATION_ERROR.defaultMessage(),
                    Map.of("termsAccepted", "Please accept the terms, privacy notice and cancellation/refund policy."));
        }
        String hash = sha256(json.writeValueAsString(req));
        Optional<IdempotencyRecord> prior = idempotency.findByScopeAndIdempotencyKey(IDEMPOTENCY_SCOPE, key);
        if (prior.isPresent()) {
            return replay(prior.get(), hash);
        }
        QuoteService.Priced priced = quotes.price(req);
        String termsVersion = settings.get().termsVersion();
        if (termsVersion == null || termsVersion.isBlank()) {
            throw new BusinessException(ErrorCode.REGISTRATION_CLOSED, "Registration terms are not published yet.");
        }
        if (priced.breakdown().payableTotal() <= 0) {
            // Confirmation requires a captured payment (A8); a zero total cannot be paid through Razorpay.
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "The booking total must be greater than zero.");
        }
        Map<PoolNight, Long> poolIds = holdService.poolIds();
        holdService.expireLapsedBlocking(priced.booking().participants().stream()
                .filter(ValidatedBooking.Participant::hasAccommodation)
                .flatMap(p -> p.nights().stream().map(n -> poolIds.get(new PoolNight(n, p.accommodationType(), p.pool()))))
                .filter(Objects::nonNull).collect(Collectors.toSet()));
        Attempt attempt;
        try {
            attempt = tx.execute(s -> insertBooking(priced, key, hash, termsVersion));
        } catch (DataIntegrityViolationException e) {
            // A concurrent request with the same key committed first (uk_idempotency): return its result.
            Optional<IdempotencyRecord> raced = idempotency.findByScopeAndIdempotencyKey(IDEMPOTENCY_SCOPE, key);
            if (raced.isPresent()) {
                return replay(raced.get(), hash);
            }
            throw e;
        }
        return openProviderOrder(attempt);
    }

    private Attempt insertBooking(QuoteService.Priced priced, String key, String hash, String termsVersion) {
        Instant now = clock.instant();
        if (!settings.currentState().isOpen()) {
            throw new BusinessException(ErrorCode.REGISTRATION_CLOSED);
        }
        // First write: a concurrent duplicate key waits here, then fails on uk_idempotency (docs/17 §7.4 step 1).
        IdempotencyRecord record = idempotency.saveAndFlush(
                new IdempotencyRecord(IDEMPOTENCY_SCOPE, key, hash, now.plus(IDEMPOTENCY_TTL)));
        ValidatedBooking vb = priced.booking();
        PriceCalculator.Breakdown price = priced.breakdown();
        Booking booking = new Booking(references.next(), vb.primaryMobile(), vb.additionalMobile(), vb.email(),
                vb.preferredLanguage(), priced.pricing().getId(), price.registrationTotal(), price.accommodationGross(),
                price.accommodationSubsidy(), termsVersion, now);
        em.persist(booking);
        BookingPriceSnapshot snapshot = BookingPriceSnapshot.original(booking.getId(), priced.pricing().getId(),
                price.registrationTotal(), price.accommodationGross(), price.accommodationSubsidy());
        em.persist(snapshot);
        List<ParticipantAccommodationNight> nightRows = new ArrayList<>();
        for (PriceCalculator.ParticipantPrice pp : price.participants()) {
            ValidatedBooking.Participant p = pp.participant();
            Participant participant = new Participant(booking, (short) (p.index() + 1), p.fullName(), (short) p.age(),
                    p.ageCategory(), p.gender(), p.churchName(), p.place(), p.accommodationType(), p.matDormitory(),
                    p.accommodationPreference());
            em.persist(participant);
            for (LocalDate day : p.attendanceDates()) {
                em.persist(new ParticipantAttendance(participant.getId(), day));
            }
            for (LocalDate night : p.nights()) {
                ParticipantAccommodationNight row = new ParticipantAccommodationNight(participant.getId(), night,
                        p.accommodationType(), p.pool());
                em.persist(row);
                nightRows.add(row);
            }
            ParticipantCharge charge = new ParticipantCharge(snapshot, participant.getId(), (short) p.age(),
                    p.ageCategory(), p.accommodationType(), p.nights().size(), pp.registrationFee(),
                    pp.accommodationGross(), pp.accommodationSubsidy());
            em.persist(charge);
            for (PriceCalculator.Line line : pp.lines()) {
                em.persist(new ChargeLine(charge, ChargeLine.LineType.valueOf(line.lineType()), line.nightDate(),
                        line.type(), line.gross(), line.subsidy()));
            }
        }
        em.flush();
        AccommodationHold hold = nightRows.isEmpty() ? null : holdService.createHold(booking.getId(), nightRows);
        PaymentOrder order = newOrder(booking, (short) 1, hold);
        record.attachBooking(booking.getId());
        em.flush();
        return new Attempt(booking.getId(), booking.getPublicReference(), order.getId(), order.getReceipt(),
                order.getAmountPaise(), hold == null ? null : hold.getId());
    }

    private CheckoutView replay(IdempotencyRecord record, String hash) {
        if (!record.getRequestHash().equals(hash) || record.getBookingId() == null) {
            throw new BusinessException(ErrorCode.PAYMENT_ALREADY_PROCESSED,
                    "This request key was already used for a different booking request.");
        }
        return resume(record.getBookingId());
    }

    // ---------------------------------------------------------------- retry (A8, B1)

    /** Retry by reference + registered primary mobile. Unknown or mismatched → generic NOT_FOUND. */
    public CheckoutView retry(String reference, String mobile) {
        Optional<String> normalized = IndianMobile.normalize(mobile);
        Long bookingId = BookingReferenceGenerator.looksValid(reference) && normalized.isPresent()
                ? bookings.findIdByReference(reference).orElse(null) : null;
        if (bookingId == null || !bookings.findById(bookingId).map(Booking::getPrimaryMobile).equals(normalized)) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "No unpaid booking matches these details.");
        }
        return resume(bookingId);
    }

    /**
     * Returns the open checkout of an unpaid booking, or starts a new attempt (docs/17 §7.4 retry): an active,
     * unexpired hold and its open order are reused; otherwise a new hold and order are created.
     */
    private CheckoutView resume(Long bookingId) {
        CheckoutView current = view(bookingId);
        if (current.bookingStatus() != Booking.Status.PENDING_PAYMENT || current.razorpay() != null) {
            return current;
        }
        if (!settings.currentState().isOpen()) {
            throw new BusinessException(ErrorCode.REGISTRATION_CLOSED); // B1
        }
        Map<PoolNight, Long> poolIds = holdService.poolIds();
        holdService.expireLapsedBlocking(nights.findByBookingAndStatus(bookingId, ParticipantAccommodationNight.Status.PENDING)
                .stream().map(n -> poolIds.get(PoolNight.of(n))).filter(Objects::nonNull).collect(Collectors.toSet()));
        Attempt attempt = tx.execute(s -> newAttempt(bookingId));
        return attempt == null ? view(bookingId) : openProviderOrder(attempt);
    }

    private Attempt newAttempt(Long bookingId) {
        Booking booking = locks.lock(Booking.class, bookingId);
        if (!booking.isPendingPayment()) {
            return null;
        }
        Optional<PaymentOrder> latest = orders.findTopByBookingIdOrderByAttemptNoDesc(bookingId);
        if (latest.isPresent() && latest.get().getStatus() == PaymentOrder.Status.CREATING) {
            throw new BusinessException(ErrorCode.DATA_CONFLICT, "Payment is being prepared. Please try again in a moment.");
        }
        Optional<Long> activeHoldId = holds.findActiveIdByBooking(bookingId);
        if (activeHoldId.isPresent()) {
            AccommodationHold hold = locks.lock(AccommodationHold.class, activeHoldId.get());
            if (hold.getExpiresAt().isBefore(clock.instant())) {
                holdService.release(hold, AccommodationHold.Status.EXPIRED, AccommodationHold.CloseReason.TIMEOUT);
            } else if (latest.isPresent() && latest.get().isOpen()
                    && Objects.equals(latest.get().getAccommodationHoldId(), hold.getId())) {
                return null; // still valid: reuse (view() returns it)
            }
        }
        List<ParticipantAccommodationNight> pending = nights.findByBookingAndStatus(bookingId,
                ParticipantAccommodationNight.Status.PENDING);
        if (pending.isEmpty() && latest.isPresent() && latest.get().isOpen()) {
            return null; // no accommodation: the open order stays payable
        }
        AccommodationHold hold = pending.isEmpty() ? null : holdService.createHold(bookingId, pending);
        PaymentOrder order = newOrder(booking, (short) (orders.maxAttemptNo(bookingId) + 1), hold);
        em.flush();
        return new Attempt(bookingId, booking.getPublicReference(), order.getId(), order.getReceipt(),
                order.getAmountPaise(), hold == null ? null : hold.getId());
    }

    // ---------------------------------------------------------------- Razorpay order (outside transactions)

    private CheckoutView openProviderOrder(Attempt attempt) {
        String providerOrderId;
        try {
            providerOrderId = gateway.createOrder(attempt.amount(), "INR", attempt.receipt(),
                    Map.of("bookingReference", attempt.reference()));
        } catch (PaymentProviderException e) {
            tx.executeWithoutResult(s -> {
                locks.lock(Booking.class, attempt.bookingId());
                locks.lock(PaymentOrder.class, attempt.orderId()).markCreationFailed();
                if (attempt.holdId() != null) {
                    AccommodationHold hold = locks.lock(AccommodationHold.class, attempt.holdId());
                    if (hold.isActive()) {
                        holdService.release(hold, AccommodationHold.Status.RELEASED,
                                AccommodationHold.CloseReason.ORDER_CREATION_FAILED);
                    }
                }
            });
            throw new BusinessException(ErrorCode.PAYMENT_PROVIDER_UNAVAILABLE);
        }
        tx.executeWithoutResult(s -> {
            Booking booking = locks.lock(Booking.class, attempt.bookingId());
            locks.lock(PaymentOrder.class, attempt.orderId()).markCreated(providerOrderId);
            booking.markPaymentPending();
        });
        return view(attempt.bookingId());
    }

    /** Current checkout state; Razorpay details only while the booking is unpaid and its order is open. */
    public CheckoutView view(Long bookingId) {
        return readTx.execute(s -> {
            Booking booking = bookings.findById(bookingId).orElseThrow();
            PaymentOrder order = orders.findTopByBookingIdOrderByAttemptNoDesc(bookingId).orElse(null);
            AccommodationHold hold = holds.findActiveIdByBooking(bookingId).flatMap(holds::findById).orElse(null);
            boolean holdValid = hold != null && !hold.getExpiresAt().isBefore(clock.instant());
            boolean payable = booking.isPendingPayment() && order != null && order.isOpen()
                    && (order.getAccommodationHoldId() == null ? !hasPendingNights(bookingId)
                            : holdValid && order.getAccommodationHoldId().equals(hold.getId()));
            return new CheckoutView(booking.getPublicReference(), booking.getBookingStatus(), booking.getPaymentStatus(),
                    payable && holdValid ? hold.getExpiresAt().atZone(zone).toOffsetDateTime() : null,
                    booking.getPayableTotalPaise(), "INR",
                    payable ? new RazorpayCheckout(razorpayKeyId, order.getProviderOrderId()) : null);
        });
    }

    private boolean hasPendingNights(Long bookingId) {
        return !nights.findByBookingAndStatus(bookingId, ParticipantAccommodationNight.Status.PENDING).isEmpty();
    }

    private PaymentOrder newOrder(Booking booking, short attemptNo, AccommodationHold hold) {
        PaymentOrder order = new PaymentOrder(booking.getId(), attemptNo, hold == null ? null : hold.getId(),
                booking.getPublicReference() + "-" + attemptNo, booking.getPayableTotalPaise());
        em.persist(order);
        return order;
    }

    private static String requireIdempotencyKey(String key) {
        if (key == null || !key.matches("^[A-Za-z0-9_-]{16,64}$")) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, ErrorCode.VALIDATION_ERROR.defaultMessage(),
                    Map.of("Idempotency-Key", "Send a random key of 16–64 letters, digits, '-' or '_'."));
        }
        return key;
    }

    static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
