package com.family.camp.payment;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import com.family.camp.payment.PaymentReconciliationLog.Outcome;
import com.family.camp.payment.PaymentTransaction.ApplicationResult;
import com.family.camp.payment.PaymentTransaction.VerifiedVia;
import com.family.camp.payment.RazorpayGateway.PaymentProviderException;

/**
 * docs/17 §7.7 recovery path for missed callbacks/webhooks: every 5 minutes, open orders older than 15 minutes
 * (and younger than 48 hours) are checked against Razorpay; each payment goes through the shared §7.5 routine.
 * One payment_reconciliation_log row per check.
 */
@Service
public class PaymentReconciliationJob {

    private static final Logger log = LoggerFactory.getLogger(PaymentReconciliationJob.class);
    static final Duration MIN_AGE = Duration.ofMinutes(15);
    static final Duration MAX_AGE = Duration.ofHours(48);

    private final PaymentOrderRepository orders;
    private final PaymentReconciliationLogRepository logs;
    private final RazorpayGateway gateway;
    private final PaymentApplicationService application;
    private final Clock clock;

    public PaymentReconciliationJob(PaymentOrderRepository orders, PaymentReconciliationLogRepository logs,
            RazorpayGateway gateway, PaymentApplicationService application, Clock clock) {
        this.orders = orders;
        this.logs = logs;
        this.gateway = gateway;
        this.application = application;
        this.clock = clock;
    }

    @Scheduled(fixedDelay = 300_000, initialDelay = 60_000)
    public void run() {
        Instant now = clock.instant();
        for (Long id : orders.findOpenOrderIds(now.minus(MIN_AGE), now.minus(MAX_AGE), PageRequest.of(0, 50))) {
            try {
                reconcile(id);
            } catch (RuntimeException e) {
                log.warn("Reconciliation of payment order {} failed: {}", id, e.getClass().getSimpleName());
            }
        }
    }

    public Outcome reconcile(Long orderId) {
        PaymentOrder order = orders.findById(orderId).orElseThrow();
        String before = order.getStatus().name();
        List<RazorpayGateway.ProviderPayment> payments;
        try {
            payments = gateway.fetchOrderPayments(order.getProviderOrderId());
        } catch (PaymentProviderException e) {
            logs.save(new PaymentReconciliationLog(orderId, PaymentReconciliationLog.TriggeredBy.SCHEDULER, null, before,
                    before, Outcome.PROVIDER_ERROR, "Razorpay unavailable"));
            return Outcome.PROVIDER_ERROR;
        }
        boolean exception = false;
        for (RazorpayGateway.ProviderPayment p : payments) {
            ApplicationResult result = application.apply(
                    PaymentApplicationService.evidenceOf(p, VerifiedVia.RECONCILIATION, false)).result();
            exception |= result != null && result != ApplicationResult.CONFIRMED
                    && result != ApplicationResult.CONFIRMED_LATE_RERESERVED;
        }
        String after = orders.findById(orderId).orElseThrow().getStatus().name();
        Outcome outcome = exception ? Outcome.EXCEPTION_RAISED : before.equals(after) ? Outcome.NO_CHANGE : Outcome.UPDATED;
        String providerStatus = payments.stream().map(RazorpayGateway.ProviderPayment::status)
                .collect(Collectors.joining(","));
        logs.save(new PaymentReconciliationLog(orderId, PaymentReconciliationLog.TriggeredBy.SCHEDULER,
                providerStatus.isEmpty() ? "no_payments" : providerStatus.length() > 32 ? providerStatus.substring(0, 32) : providerStatus,
                before, after, outcome, payments.size() + " payment(s) checked"));
        return outcome;
    }
}
