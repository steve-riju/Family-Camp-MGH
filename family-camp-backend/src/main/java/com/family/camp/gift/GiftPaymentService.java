package com.family.camp.gift;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.family.camp.common.persistence.RowLocks;
import com.family.camp.notification.AdminNotification;
import com.family.camp.notification.NotificationService;
import com.family.camp.payment.PaymentApplicationService.Evidence;
import com.family.camp.payment.PaymentTransaction;
import com.family.camp.payment.PaymentTransaction.VerifiedVia;
import com.family.camp.payment.RazorpayGateway;
import com.family.camp.payment.RazorpayGateway.PaymentProviderException;

import jakarta.persistence.EntityManager;

/**
 * Applies trusted Razorpay evidence (checkout callback after signature check, signed webhook, reconciliation) to a
 * standalone gift offering. Shares the provider gateway, signatures and webhook log with bookings but never touches
 * a booking. One transaction locks gift_offering → gift_offering_payment; {@code applied_at} makes the effect
 * (PAID + one receipt email) happen exactly once however many sources report the same payment.
 */
@Service
public class GiftPaymentService {

    private static final Logger log = LoggerFactory.getLogger(GiftPaymentService.class);
    public static final String EMAIL_DEDUPE_PREFIX = "GIFT_OFFERING_RECEIPT:gift:";

    private final GiftOfferingRepository offerings;
    private final GiftOfferingPaymentRepository payments;
    private final NotificationService notifications;
    private final RazorpayGateway gateway;
    private final RowLocks locks;
    private final EntityManager em;
    private final Clock clock;
    private final TransactionTemplate tx;
    private final GiftOfferingProperties props;

    public GiftPaymentService(GiftOfferingRepository offerings, GiftOfferingPaymentRepository payments,
            NotificationService notifications, RazorpayGateway gateway, RowLocks locks, EntityManager em, Clock clock,
            PlatformTransactionManager txManager, GiftOfferingProperties props) {
        this.offerings = offerings;
        this.payments = payments;
        this.notifications = notifications;
        this.gateway = gateway;
        this.locks = locks;
        this.em = em;
        this.clock = clock;
        this.tx = new TransactionTemplate(txManager);
        this.props = props;
    }

    /** True when the Razorpay order belongs to a standalone gift offering (webhook routing). */
    public boolean ownsOrder(String providerOrderId) {
        return providerOrderId != null && offerings.findIdByProviderOrderId(providerOrderId).isPresent();
    }

    /** @return the offering status after applying, or empty when the evidence is not for a gift offering */
    public Optional<GiftOffering.Status> apply(Evidence ev) {
        if (ev.status() == null || ev.providerPaymentId() == null || ev.providerPaymentId().length() > 64
                || ev.providerOrderId() == null) {
            return Optional.empty();
        }
        Optional<Long> id = offerings.findIdByProviderOrderId(ev.providerOrderId());
        return id.map(giftId -> tx.execute(s -> applyLocked(giftId, ev)));
    }

    private GiftOffering.Status applyLocked(Long giftId, Evidence ev) {
        Instant now = clock.instant();
        GiftOffering gift = locks.lock(GiftOffering.class, giftId);
        GiftOfferingPayment payment = payments.findIdByProviderPaymentId(ev.providerPaymentId())
                .map(pid -> locks.lock(GiftOfferingPayment.class, pid))
                .orElse(null);
        if (payment == null) {
            payment = new GiftOfferingPayment(giftId, ev.providerPaymentId(), ev.amountPaise(), ev.currency(),
                    ev.method(), ev.via(), ev.signatureVerified());
            em.persist(payment); // offering already locked
        }
        payment.advance(ev.status(), ev.amountPaise(), ev.currency(), ev.method(), ev.errorCode(),
                ev.errorDescription(), ev.signatureVerified(), now);
        em.flush();
        if (payment.isApplied() || payment.getStatus() != PaymentTransaction.Status.CAPTURED) {
            if (!payment.isApplied() && payment.getStatus() == PaymentTransaction.Status.FAILED) {
                gift.markFailed();
            }
            return gift.getStatus();
        }
        GiftOfferingPayment.Result result;
        if (payment.getAmountPaise() != gift.getAmountPaise() || !gift.getCurrency().equals(payment.getCurrency())) {
            result = GiftOfferingPayment.Result.AMOUNT_MISMATCH;
            notifications.notifyAdmins(AdminNotification.Type.PAYMENT_AMOUNT_MISMATCH, AdminNotification.Severity.CRITICAL,
                    "Gift offering payment amount mismatch",
                    "A payment for standalone gift offering " + gift.getReceiptNumber()
                            + " does not match the offering amount or currency. It is recorded and awaits review.",
                    null, "gift_offering", gift.getId(), "GIFT_AMOUNT_MISMATCH:payment:" + payment.getId());
        } else if (gift.getStatus() == GiftOffering.Status.PAID) {
            result = GiftOfferingPayment.Result.DUPLICATE_PAYMENT;
            notifications.notifyAdmins(AdminNotification.Type.DUPLICATE_PAYMENT, AdminNotification.Severity.WARNING,
                    "Duplicate gift offering payment",
                    "An additional payment was received for standalone gift offering " + gift.getReceiptNumber()
                            + ", which was already paid. It is recorded and awaits review.",
                    null, "gift_offering", gift.getId(), "GIFT_DUPLICATE_PAYMENT:payment:" + payment.getId());
        } else {
            result = GiftOfferingPayment.Result.APPLIED;
            gift.markPaid(payment.getProviderPaymentId(), payment.getMethod(), ev.via(), now);
            if (gift.getContributorEmail() != null) {
                notifications.queueGiftOfferingReceipt(gift.getId(), gift.getContributorEmail(),
                        EMAIL_DEDUPE_PREFIX + gift.getId());
            }
        }
        payment.markApplied(result, now);
        em.flush();
        return gift.getStatus();
    }

    /**
     * Asks Razorpay for the order's payments and applies each (missed callback/webhook). Provider trouble leaves the
     * offering unchanged. @return false when Razorpay could not be reached
     */
    public boolean reconcile(Long giftId) {
        GiftOffering gift = offerings.findById(giftId).orElseThrow();
        if (gift.getProviderOrderId() == null) {
            return true;
        }
        List<RazorpayGateway.ProviderPayment> found;
        try {
            found = gateway.fetchOrderPayments(gift.getProviderOrderId());
        } catch (PaymentProviderException e) {
            return false;
        }
        for (RazorpayGateway.ProviderPayment p : found) {
            if (gift.getProviderOrderId().equals(p.orderId())) {
                apply(com.family.camp.payment.PaymentApplicationService.evidenceOf(p, VerifiedVia.RECONCILIATION, false));
            }
        }
        return true;
    }

    /**
     * Every 5 minutes: unpaid offerings older than 15 minutes are checked with Razorpay; those older than
     * {@code app.gift-offering.expire-after} with no captured payment are marked EXPIRED (a later payment still applies).
     */
    @Scheduled(fixedDelay = 300_000, initialDelay = 90_000)
    public void reconcileOpen() {
        Instant now = clock.instant();
        for (Long id : offerings.findOpenIds(now.minusSeconds(15 * 60), PageRequest.of(0, 50))) {
            try {
                if (reconcile(id)) {
                    tx.executeWithoutResult(s -> {
                        GiftOffering g = locks.lock(GiftOffering.class, id);
                        if (g.getCreatedAt().isBefore(now.minus(props.expireAfter()))) {
                            g.markExpired();
                        }
                    });
                }
            } catch (RuntimeException e) {
                log.warn("Reconciliation of gift offering {} failed: {}", id, e.getClass().getSimpleName());
            }
        }
    }
}
