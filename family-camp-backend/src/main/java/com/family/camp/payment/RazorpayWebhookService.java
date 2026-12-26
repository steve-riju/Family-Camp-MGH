package com.family.camp.payment;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Clock;
import java.util.HexFormat;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.family.camp.audit.ClientIp;
import com.family.camp.audit.SecurityEvent;
import com.family.camp.audit.SecurityEventService;
import com.family.camp.gift.GiftPaymentService;
import com.family.camp.payment.PaymentTransaction.VerifiedVia;
import com.family.camp.payment.PaymentWebhookEvent.ProcessingStatus;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * docs/17 §7.7. Verify the signature over the raw body; W1 persists the event (2xx only after it commits);
 * the shared §7.5 routine applies it; W3 records the processing result. Events are handled by the payment
 * entity they carry, not by a hard-coded list of event names (docs/08 §6): any signed event with
 * payload.payment.entity is applied by payment id; everything else is IGNORED.
 */
@Service
public class RazorpayWebhookService {

    private static final Logger log = LoggerFactory.getLogger(RazorpayWebhookService.class);

    public enum Response { ACCEPTED, REJECTED }

    private final RazorpaySignatures signatures;
    private final PaymentWebhookEventRepository events;
    private final PaymentApplicationService application;
    private final SecurityEventService securityEvents;
    private final ObjectMapper json;
    private final Clock clock;
    private final TransactionTemplate tx;
    private final GiftPaymentService giftPayments;

    public RazorpayWebhookService(RazorpaySignatures signatures, PaymentWebhookEventRepository events,
            PaymentApplicationService application, SecurityEventService securityEvents, ObjectMapper json, Clock clock,
            PlatformTransactionManager txManager, GiftPaymentService giftPayments) {
        this.giftPayments = giftPayments;
        this.signatures = signatures;
        this.events = events;
        this.application = application;
        this.securityEvents = securityEvents;
        this.json = json;
        this.clock = clock;
        this.tx = new TransactionTemplate(txManager);
    }

    public Response handle(byte[] rawBody, String signature, String eventId) {
        String sha = sha256(rawBody);
        JsonNode root = signatures.webhookValid(rawBody, signature) ? parse(rawBody) : null;
        if (root == null) {
            if (!signatures.webhookConfigured()) {
                log.warn("Razorpay webhook received but RAZORPAY_WEBHOOK_SECRET is not configured");
            }
            tx.executeWithoutResult(s -> {
                events.save(PaymentWebhookEvent.rejected(eventId, sha));
                securityEvents.record(SecurityEvent.Type.WEBHOOK_SIGNATURE_INVALID, ClientIp.current(), "razorpay");
            });
            return Response.REJECTED;
        }
        String eventType = text(root.path("event"));
        JsonNode payment = root.path("payload").path("payment").path("entity");
        String paymentId = text(payment.path("id"));
        String orderId = text(payment.path("order_id"));
        if (orderId == null) {
            orderId = text(root.path("payload").path("order").path("entity").path("id"));
        }
        String validEventId = eventId == null || eventId.isBlank() || eventId.length() > 64 ? null : eventId;

        PaymentWebhookEvent event;
        try {
            PaymentWebhookEvent received = PaymentWebhookEvent.received(validEventId, sha, truncate(eventType),
                    truncate(orderId), truncate(paymentId), new String(rawBody, StandardCharsets.UTF_8));
            event = tx.execute(s -> events.saveAndFlush(received));
        } catch (DataIntegrityViolationException duplicate) {
            event = events.findByProviderEventIdAndSignatureValidTrue(validEventId).orElseThrow(() -> duplicate);
            if (event.isDone()) {
                return Response.ACCEPTED; // redelivery of a processed event
            }
        }

        ProcessingStatus result;
        String error = null;
        try {
            if (paymentId == null || payment.isMissingNode()) {
                result = ProcessingStatus.IGNORED;
            } else {
                PaymentApplicationService.Evidence evidence = PaymentApplicationService.evidenceOf(
                        RazorpayHttpGateway.toPayment(payment), VerifiedVia.WEBHOOK, true);
                if (giftPayments.ownsOrder(evidence.providerOrderId())) {
                    // V14 standalone gift offering: its own records, never a booking.
                    result = giftPayments.apply(evidence).isPresent() ? ProcessingStatus.PROCESSED : ProcessingStatus.IGNORED;
                } else {
                    PaymentApplicationService.Outcome outcome = application.apply(evidence);
                    result = outcome.matched() || outcome.transactionStatus() != null ? ProcessingStatus.PROCESSED
                            : ProcessingStatus.IGNORED;
                }
            }
        } catch (RuntimeException e) {
            result = ProcessingStatus.FAILED;
            error = e.getClass().getSimpleName();
            log.warn("Razorpay webhook event {} failed: {}", event.getId(), error);
        }
        Long id = event.getId();
        ProcessingStatus finalResult = result;
        String finalError = error;
        tx.executeWithoutResult(s -> events.findById(id).orElseThrow().finish(finalResult, finalError, clock.instant()));
        return Response.ACCEPTED;
    }

    private JsonNode parse(byte[] body) {
        try {
            JsonNode node = json.readTree(body);
            return node != null && node.isObject() ? node : null;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String text(JsonNode node) {
        return node == null || node.isMissingNode() || node.isNull() ? null : node.asString();
    }

    private static String truncate(String value) {
        return value == null || value.length() <= 64 ? value : null;
    }

    private static String sha256(byte[] body) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(body));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
