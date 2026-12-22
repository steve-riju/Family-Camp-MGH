package com.family.camp.payment;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.family.camp.booking.Booking;
import com.family.camp.booking.DuplicateService;
import com.family.camp.booking.ParticipantAccommodationNight;
import com.family.camp.booking.ParticipantAccommodationNightRepository;
import com.family.camp.common.persistence.RowLocks;
import com.family.camp.inventory.AccommodationHold;
import com.family.camp.inventory.AccommodationHoldItem;
import com.family.camp.inventory.AccommodationHoldRepository;
import com.family.camp.inventory.HoldService;
import com.family.camp.notification.AdminNotification;
import com.family.camp.notification.EmailOutbox;
import com.family.camp.notification.NotificationService;
import com.family.camp.payment.PaymentTransaction.ApplicationResult;
import com.family.camp.payment.PaymentTransaction.VerifiedVia;
import com.family.camp.settings.CampSettingsService;

import jakarta.persistence.EntityManager;

/**
 * docs/17 §7.5: the single routine that applies provider evidence (checkout callback, webhook, reconciliation).
 * Evidence is gathered outside any transaction; then one transaction locks booking → payment_order →
 * payment_transaction → accommodation_hold → inventory_pool. {@code applied_at} makes the booking and inventory
 * effect happen exactly once however many sources report the same payment.
 */
@Service
public class PaymentApplicationService {

    /** Trusted provider data for one payment (never the browser's word). */
    public record Evidence(String providerOrderId, String providerPaymentId, PaymentTransaction.Status status,
            long amountPaise, String currency, String method, String errorCode, String errorDescription,
            VerifiedVia via, boolean signatureVerified) {
    }

    /** Booking state after application; {@code result} is null while the payment is not captured. */
    public record Outcome(boolean matched, String bookingReference, Booking.Status bookingStatus,
            Booking.PaymentStatus paymentStatus, PaymentTransaction.Status transactionStatus, ApplicationResult result) {

        static Outcome unmatched() {
            return new Outcome(false, null, null, null, null, null);
        }
    }

    private final PaymentOrderRepository orders;
    private final PaymentTransactionRepository transactions;
    private final PaymentReviewCaseRepository reviewCases;
    private final AccommodationHoldRepository holds;
    private final ParticipantAccommodationNightRepository nights;
    private final HoldService holdService;
    private final NotificationService notifications;
    private final CampSettingsService settings;
    private final RowLocks locks;
    private final EntityManager em;
    private final Clock clock;
    private final TransactionTemplate tx;
    private final DuplicateService duplicates;

    public PaymentApplicationService(PaymentOrderRepository orders, PaymentTransactionRepository transactions,
            PaymentReviewCaseRepository reviewCases, AccommodationHoldRepository holds,
            ParticipantAccommodationNightRepository nights, HoldService holdService, NotificationService notifications,
            CampSettingsService settings, RowLocks locks, EntityManager em, Clock clock,
            PlatformTransactionManager txManager, DuplicateService duplicates) {
        this.duplicates = duplicates;
        this.orders = orders;
        this.transactions = transactions;
        this.reviewCases = reviewCases;
        this.holds = holds;
        this.nights = nights;
        this.holdService = holdService;
        this.notifications = notifications;
        this.settings = settings;
        this.locks = locks;
        this.em = em;
        this.clock = clock;
        this.tx = new TransactionTemplate(txManager);
    }

    /** Maps a Razorpay payment entity; null status = not a payment state we act on. */
    public static Evidence evidenceOf(RazorpayGateway.ProviderPayment p, VerifiedVia via, boolean signatureVerified) {
        return new Evidence(p.orderId(), p.id(), mapStatus(p.status()), p.amount(), p.currency(), p.method(),
                p.errorCode(), p.errorDescription(), via, signatureVerified);
    }

    /** Razorpay payment.status → local status; "refunded" was captured first (refunds are recorded manually). */
    static PaymentTransaction.Status mapStatus(String status) {
        if (status == null) {
            return null;
        }
        return switch (status) {
            case "created" -> PaymentTransaction.Status.CREATED;
            case "authorized" -> PaymentTransaction.Status.AUTHORIZED;
            case "captured", "refunded" -> PaymentTransaction.Status.CAPTURED;
            case "failed" -> PaymentTransaction.Status.FAILED;
            default -> null;
        };
    }

    public Outcome apply(Evidence ev) {
        if (ev.status() == null || ev.providerPaymentId() == null || ev.providerPaymentId().length() > 64) {
            return Outcome.unmatched();
        }
        Optional<Long> orderId = ev.providerOrderId() == null ? Optional.empty()
                : orders.findIdByProviderOrderId(ev.providerOrderId());
        if (orderId.isEmpty()) {
            // No booking to change: record for an admin, never drop money silently.
            if (ev.status() == PaymentTransaction.Status.CAPTURED) {
                tx.executeWithoutResult(s -> notifications.notifyAdmins(AdminNotification.Type.UNMATCHED_PAYMENT,
                        AdminNotification.Severity.CRITICAL, "Payment for an unknown order",
                        "A captured Razorpay payment does not match any booking order. Check the Razorpay dashboard.",
                        null, "razorpay_payment", ev.providerPaymentId(), "UNMATCHED_PAYMENT:" + ev.providerPaymentId()));
            }
            return Outcome.unmatched();
        }
        Long bookingId = orders.findBookingId(orderId.get()).orElseThrow();
        return tx.execute(s -> applyLocked(bookingId, orderId.get(), ev));
    }

    private Outcome applyLocked(Long bookingId, Long orderId, Evidence ev) {
        Instant now = clock.instant();
        Booking booking = locks.lock(Booking.class, bookingId);
        PaymentOrder order = locks.lock(PaymentOrder.class, orderId);
        PaymentTransaction txn = transactions.findIdByProviderPaymentId(ev.providerPaymentId())
                .map(id -> locks.lock(PaymentTransaction.class, id))
                .orElse(null);
        if (txn == null) {
            txn = new PaymentTransaction(orderId, bookingId, ev.providerPaymentId(), PaymentTransaction.Status.CREATED,
                    ev.amountPaise(), ev.currency(), ev.method(), ev.via(), ev.signatureVerified());
            em.persist(txn); // booking already locked (L3)
        }
        txn.advance(ev.status(), ev.amountPaise(), ev.currency(), ev.method(), ev.errorCode(), ev.errorDescription(),
                ev.signatureVerified(), now);
        em.flush();
        if (txn.isApplied() || txn.getStatus() != PaymentTransaction.Status.CAPTURED) {
            if (!txn.isApplied() && txn.getStatus() == PaymentTransaction.Status.FAILED) {
                booking.markPaymentFailed();
                order.markAttempted();
            }
            return outcome(booking, txn);
        }

        ApplicationResult result;
        if (txn.getAmountPaise() != order.getAmountPaise() || !order.getCurrency().equals(txn.getCurrency())) {
            boolean currency = !order.getCurrency().equals(txn.getCurrency());
            result = ApplicationResult.AMOUNT_MISMATCH;
            review(booking, txn, currency ? PaymentReviewCase.Reason.CURRENCY_MISMATCH : PaymentReviewCase.Reason.AMOUNT_MISMATCH,
                    AdminNotification.Type.PAYMENT_AMOUNT_MISMATCH, AdminNotification.Severity.CRITICAL,
                    "Payment amount or currency mismatch", "does not match the order amount or currency");
        } else {
            order.markPaid();
            result = switch (booking.getBookingStatus()) {
                case CONFIRMED, PAYMENT_REVIEW -> {
                    review(booking, txn, PaymentReviewCase.Reason.DUPLICATE_PAYMENT, AdminNotification.Type.DUPLICATE_PAYMENT,
                            AdminNotification.Severity.WARNING, "Duplicate payment", "is an additional payment for an already paid booking");
                    yield ApplicationResult.DUPLICATE_PAYMENT;
                }
                case CANCELLED -> {
                    review(booking, txn, PaymentReviewCase.Reason.CANCELLED_BOOKING_PAYMENT,
                            AdminNotification.Type.CANCELLED_BOOKING_PAYMENT, AdminNotification.Severity.CRITICAL,
                            "Payment on a cancelled booking", "was received for a cancelled booking"); // B4
                    yield ApplicationResult.CANCELLED_BOOKING;
                }
                case PENDING_PAYMENT -> applyToUnpaidBooking(booking, txn, now);
            };
        }
        txn.markApplied(result, now);
        em.flush();
        return outcome(booking, txn);
    }

    private ApplicationResult applyToUnpaidBooking(Booking booking, PaymentTransaction txn, Instant now) {
        ApplicationResult result;
        Optional<Long> activeHoldId = holds.findActiveIdByBooking(booking.getId());
        if (activeHoldId.isPresent()) {
            // Convert the booking's single active hold, whichever attempt created it, even if just past expiry.
            AccommodationHold hold = locks.lock(AccommodationHold.class, activeHoldId.get());
            Set<Long> heldNightIds = holdService.convert(hold).stream()
                    .map(AccommodationHoldItem::getAccommodationNightId).collect(Collectors.toSet());
            List<ParticipantAccommodationNight> pending = pendingNights(booking);
            pending.stream().filter(n -> heldNightIds.contains(n.getId()))
                    .forEach(n -> n.settle(ParticipantAccommodationNight.Status.CONFIRMED));
            if (pending.stream().anyMatch(n -> !heldNightIds.contains(n.getId()))) {
                throw new IllegalStateException("booking " + booking.getId() + " has pending nights outside its active hold");
            }
            booking.confirm(now);
            result = ApplicationResult.CONFIRMED;
        } else {
            List<ParticipantAccommodationNight> pending = pendingNights(booking);
            if (pending.isEmpty()) {
                booking.confirm(now); // no accommodation (D8)
                result = ApplicationResult.CONFIRMED;
            } else if (holdService.reservePaid(pending)) {
                pending.forEach(n -> n.settle(ParticipantAccommodationNight.Status.CONFIRMED)); // D10 / A9b
                booking.confirm(now);
                result = ApplicationResult.CONFIRMED_LATE_RERESERVED;
            } else {
                pending.forEach(n -> n.settle(ParticipantAccommodationNight.Status.PAYMENT_REVIEW));
                booking.markPaymentReview();
                review(booking, txn, PaymentReviewCase.Reason.LATE_PAYMENT_NO_INVENTORY,
                        AdminNotification.Type.LATE_PAYMENT_REVIEW, AdminNotification.Severity.WARNING,
                        "Late payment needs review",
                        "arrived after the accommodation hold expired and the places are no longer available");
                return ApplicationResult.PAYMENT_REVIEW;
            }
        }
        em.flush();
        if (!settings.currentState().isOpen()) {
            notifications.notifyAdmins(AdminNotification.Type.PAYMENT_AFTER_REGISTRATION_CLOSE,
                    AdminNotification.Severity.INFO, "Booking confirmed after registration closed",
                    "Booking " + booking.getPublicReference() + " was confirmed after registration closed (A9).",
                    booking.getId(), "booking", booking.getId(), "PAYMENT_AFTER_CLOSE:booking:" + booking.getId());
        }
        notifications.queueEmail(booking.getId(), EmailOutbox.Template.BOOKING_CONFIRMATION, booking.getEmail(),
                "BOOKING_CONFIRMATION:booking:" + booking.getId());
        notifications.queueEmail(booking.getId(), EmailOutbox.Template.PAYMENT_RECEIPT, booking.getEmail(),
                "PAYMENT_RECEIPT:txn:" + txn.getId());
        duplicates.notifyIfSuspected(booking.getId(), booking.getPublicReference()); // D6: warn only
        return result;
    }

    private List<ParticipantAccommodationNight> pendingNights(Booking booking) {
        return nights.findByBookingAndStatus(booking.getId(), ParticipantAccommodationNight.Status.PENDING);
    }

    private void review(Booking booking, PaymentTransaction txn, PaymentReviewCase.Reason reason,
            AdminNotification.Type type, AdminNotification.Severity severity, String title, String what) {
        reviewCases.save(new PaymentReviewCase(booking.getId(), txn.getId(), reason));
        notifications.notifyAdmins(type, severity, title,
                "A payment on booking " + booking.getPublicReference() + " " + what + ". It is recorded and awaits review.",
                booking.getId(), "payment_transaction", txn.getId(), type + ":txn:" + txn.getId());
    }

    private static Outcome outcome(Booking booking, PaymentTransaction txn) {
        return new Outcome(true, booking.getPublicReference(), booking.getBookingStatus(), booking.getPaymentStatus(),
                txn.getStatus(), txn.getApplicationResult());
    }
}
