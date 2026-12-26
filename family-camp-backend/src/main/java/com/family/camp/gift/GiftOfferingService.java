package com.family.camp.gift;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.ZoneId;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;
import com.family.camp.common.persistence.RowLocks;
import com.family.camp.common.validation.IndianMobile;
import com.family.camp.config.AppProperties;
import com.family.camp.gift.GiftOfferingDtos.AccessRequest;
import com.family.camp.gift.GiftOfferingDtos.CreateRequest;
import com.family.camp.gift.GiftOfferingDtos.OfferingView;
import com.family.camp.gift.GiftOfferingDtos.PublicStatus;
import com.family.camp.gift.GiftOfferingDtos.RazorpayCheckout;
import com.family.camp.gift.GiftOfferingDtos.Receipt;
import com.family.camp.gift.GiftOfferingDtos.VerifyRequest;
import com.family.camp.payment.PaymentApplicationService;
import com.family.camp.payment.PaymentTransaction.VerifiedVia;
import com.family.camp.payment.RazorpayGateway;
import com.family.camp.payment.RazorpayGateway.PaymentProviderException;
import com.family.camp.payment.RazorpaySignatures;
import com.family.camp.settings.CampSettingsService;

import jakarta.persistence.EntityManager;

/**
 * Public standalone gift offering flow (V14): validate → offering row (CREATING) → Razorpay order (outside any
 * transaction) → PENDING. Payment is confirmed only by {@link GiftPaymentService} from provider evidence; the browser
 * callback is a signal to verify, never proof. Available at any time (independent of the registration window).
 */
@Service
public class GiftOfferingService {

    private static final char[] ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ".toCharArray();
    private static final Pattern RECEIPT = Pattern.compile("^[A-Z0-9]{2,8}-[2-9A-HJKMNP-Z]{6}$");
    private static final Pattern TOKEN = Pattern.compile("^[A-Za-z0-9_-]{43}$");
    private static final Pattern CONTROL = Pattern.compile("[\\p{Cntrl}]");

    private final GiftOfferingRepository offerings;
    private final GiftPaymentService payments;
    private final RazorpayGateway gateway;
    private final RazorpaySignatures signatures;
    private final CampSettingsService settings;
    private final GiftOfferingProperties props;
    private final RowLocks locks;
    private final EntityManager em;
    private final TransactionTemplate tx;
    private final TransactionTemplate readTx;
    private final String razorpayKeyId;
    private final ZoneId zone;
    private final SecureRandom random = new SecureRandom();

    public GiftOfferingService(GiftOfferingRepository offerings, GiftPaymentService payments, RazorpayGateway gateway,
            RazorpaySignatures signatures, CampSettingsService settings, GiftOfferingProperties props, RowLocks locks,
            EntityManager em, PlatformTransactionManager txManager, AppProperties app, Clock clock) {
        this.offerings = offerings;
        this.payments = payments;
        this.gateway = gateway;
        this.signatures = signatures;
        this.settings = settings;
        this.props = props;
        this.locks = locks;
        this.em = em;
        this.tx = new TransactionTemplate(txManager);
        this.readTx = new TransactionTemplate(txManager);
        this.readTx.setReadOnly(true);
        this.razorpayKeyId = app.razorpay().keyId();
        this.zone = app.businessZone();
    }

    /** Validated, normalised input; its hash is the idempotency fingerprint. */
    record Valid(long amountPaise, String name, String mobile, String email) {
        String fingerprint() {
            return sha256(amountPaise + "|" + nz(name) + "|" + nz(mobile) + "|" + nz(email));
        }
    }

    // ------------------------------------------------------------------ create

    public OfferingView create(CreateRequest req, String idempotencyKey) {
        String key = requireIdempotencyKey(idempotencyKey);
        Valid v = validate(req);
        String hash = v.fingerprint();
        Optional<Long> prior = offerings.findIdByIdempotencyKey(key);
        if (prior.isPresent()) {
            return replay(prior.get(), hash);
        }
        Long id;
        try {
            id = tx.execute(s -> {
                GiftOffering g = new GiftOffering(nextReceipt(), newToken(), v.name(), v.mobile(), v.email(),
                        v.amountPaise(), key, hash);
                em.persist(g);
                em.flush();
                return g.getId();
            });
        } catch (DataIntegrityViolationException e) {
            // Same key committed concurrently (uk_gift_idempotency): return that offering.
            Optional<Long> raced = offerings.findIdByIdempotencyKey(key);
            if (raced.isPresent()) {
                return replay(raced.get(), hash);
            }
            throw e;
        }
        return openProviderOrder(id);
    }

    private OfferingView replay(Long id, String hash) {
        GiftOffering g = offerings.findById(id).orElseThrow();
        if (!g.getRequestHash().equals(hash)) {
            throw new BusinessException(ErrorCode.PAYMENT_ALREADY_PROCESSED,
                    "This request key was already used for a different gift offering.");
        }
        if (g.getStatus() == GiftOffering.Status.CREATION_FAILED) {
            Boolean restarted = tx.execute(s -> {
                GiftOffering locked = locks.lock(GiftOffering.class, id);
                if (locked.getStatus() != GiftOffering.Status.CREATION_FAILED) {
                    return false;
                }
                locked.restartCreation();
                return true;
            });
            if (Boolean.TRUE.equals(restarted)) {
                return openProviderOrder(id);
            }
        }
        if (g.getStatus() == GiftOffering.Status.CREATING) {
            throw new BusinessException(ErrorCode.DATA_CONFLICT, "Payment is being prepared. Please try again in a moment.");
        }
        return view(id);
    }

    private OfferingView openProviderOrder(Long id) {
        GiftOffering g = offerings.findById(id).orElseThrow();
        String orderId;
        try {
            orderId = gateway.createOrder(g.getAmountPaise(), "INR", g.getReceiptNumber(),
                    Map.of("giftOfferingReceipt", g.getReceiptNumber(), "type", "STANDALONE_GIFT_OFFERING"));
        } catch (PaymentProviderException e) {
            tx.executeWithoutResult(s -> locks.lock(GiftOffering.class, id).markCreationFailed());
            throw new BusinessException(ErrorCode.PAYMENT_PROVIDER_UNAVAILABLE);
        }
        tx.executeWithoutResult(s -> locks.lock(GiftOffering.class, id).markOrderCreated(orderId));
        return view(id);
    }

    // ------------------------------------------------------------------ verify and status

    /** Razorpay checkout callback: order must belong to this offering and the signature must verify. */
    public OfferingView verify(VerifyRequest req) {
        GiftOffering g = find(req.receiptNumber(), req.accessToken());
        if (!req.razorpayOrderId().equals(g.getProviderOrderId())
                || !signatures.checkoutValid(req.razorpayOrderId(), req.razorpayPaymentId(), req.razorpaySignature())) {
            throw new BusinessException(ErrorCode.PAYMENT_AMOUNT_MISMATCH, "The payment could not be verified for this gift offering.");
        }
        RazorpayGateway.ProviderPayment payment;
        try {
            payment = gateway.fetchPayment(req.razorpayPaymentId());
        } catch (PaymentProviderException e) {
            throw new BusinessException(ErrorCode.PAYMENT_PROVIDER_UNAVAILABLE); // webhook/reconciliation still apply it
        }
        if (!req.razorpayOrderId().equals(payment.orderId())) {
            throw new BusinessException(ErrorCode.PAYMENT_AMOUNT_MISMATCH, "The payment does not belong to this order.");
        }
        payments.apply(PaymentApplicationService.evidenceOf(payment, VerifiedVia.CHECKOUT_CALLBACK, true));
        return view(g.getId());
    }

    /** Current state; with {@code refresh} an unpaid offering is first checked with Razorpay (never a new payment). */
    public OfferingView status(AccessRequest req) {
        GiftOffering g = find(req.receiptNumber(), req.accessToken());
        if (Boolean.TRUE.equals(req.refresh()) && g.isPayable()) {
            payments.reconcile(g.getId());
        }
        return view(g.getId());
    }

    private GiftOffering find(String receipt, String token) {
        Long id = receipt != null && RECEIPT.matcher(receipt).matches() && token != null && TOKEN.matcher(token).matches()
                ? offerings.findIdByReceiptNumber(receipt).orElse(null) : null;
        GiftOffering g = id == null ? null : offerings.findById(id).orElse(null);
        if (g == null || !MessageDigest.isEqual(g.getAccessToken().getBytes(StandardCharsets.US_ASCII),
                token.getBytes(StandardCharsets.US_ASCII))) {
            throw new BusinessException(ErrorCode.NOT_FOUND, "No gift offering matches this receipt link.");
        }
        return g;
    }

    OfferingView view(Long id) {
        return readTx.execute(s -> {
            GiftOffering g = offerings.findById(id).orElseThrow();
            PublicStatus status = publicStatus(g);
            RazorpayCheckout checkout = g.isPayable() ? new RazorpayCheckout(razorpayKeyId, g.getProviderOrderId()) : null;
            Receipt receipt = status == PublicStatus.SUCCESSFUL || status == PublicStatus.PARTIALLY_REFUNDED
                    ? new Receipt(settings.get().eventName(), g.getReceiptNumber(), g.getContributorName(),
                            g.getContributorMobile(), g.getContributorEmail(), g.getAmountPaise(), g.getCurrency(),
                            g.getPaidAt().atZone(zone).toOffsetDateTime(), g.getProviderPaymentId(), g.getRefundedPaise())
                    : null;
            return new OfferingView(g.getReceiptNumber(), g.getAccessToken(), status, g.getAmountPaise(), g.getCurrency(),
                    checkout, receipt);
        });
    }

    static PublicStatus publicStatus(GiftOffering g) {
        return switch (g.getStatus()) {
            case PAID -> switch (g.getRefundStatus()) {
                case NONE -> PublicStatus.SUCCESSFUL;
                case PARTIALLY_REFUNDED -> PublicStatus.PARTIALLY_REFUNDED;
                case REFUNDED -> PublicStatus.REFUNDED;
            };
            case CREATING, PENDING -> PublicStatus.PENDING;
            case FAILED, CREATION_FAILED -> PublicStatus.FAILED;
            case EXPIRED -> PublicStatus.NOT_COMPLETED;
        };
    }

    // ------------------------------------------------------------------ validation

    Valid validate(CreateRequest req) {
        Map<String, String> errors = new LinkedHashMap<>();
        Long amount = req.amountPaise();
        if (amount == null) {
            errors.put("amountPaise", "is required");
        } else if (amount < GiftOfferingProperties.MIN_PAISE) {
            errors.put("amountPaise", amount <= 0 ? "must be greater than zero" : "must be at least ₹1");
        } else if (amount > props.maxPaise()) {
            errors.put("amountPaise", "is larger than the portal can accept");
        }
        String name = clean(req.contributorName());
        if (name != null && CONTROL.matcher(name).find()) {
            errors.put("contributorName", "contains characters that are not allowed");
        }
        String mobile = null;
        String rawMobile = clean(req.contributorMobile());
        if (rawMobile != null) {
            mobile = IndianMobile.normalize(rawMobile).orElse(null);
            if (mobile == null) {
                errors.put("contributorMobile", "must be a 10-digit Indian mobile number");
            }
        }
        String email = clean(req.contributorEmail());
        if (email != null && (CONTROL.matcher(email).find() || !email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$"))) {
            errors.put("contributorEmail", "must be a valid email address");
        }
        if (!errors.isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, ErrorCode.VALIDATION_ERROR.defaultMessage(), errors);
        }
        return new Valid(amount, name, mobile, email);
    }

    private static String clean(String s) {
        if (s == null) {
            return null;
        }
        String t = s.strip().replaceAll("\\s{2,}", " ");
        return t.isEmpty() ? null : t;
    }

    private String nextReceipt() {
        for (int attempt = 0; attempt < 20; attempt++) {
            StringBuilder sb = new StringBuilder(props.receiptPrefix()).append('-');
            for (int i = 0; i < 6; i++) {
                sb.append(ALPHABET[random.nextInt(ALPHABET.length)]);
            }
            if (!offerings.existsByReceiptNumber(sb.toString())) {
                return sb.toString(); // a concurrent duplicate still fails on uk_gift_receipt
            }
        }
        throw new IllegalStateException("could not generate a unique gift receipt number");
    }

    private String newToken() {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static String requireIdempotencyKey(String key) {
        if (key == null || !key.matches("^[A-Za-z0-9_-]{16,64}$")) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, ErrorCode.VALIDATION_ERROR.defaultMessage(),
                    Map.of("Idempotency-Key", "Send a random key of 16–64 letters, digits, '-' or '_'."));
        }
        return key;
    }

    private static String nz(String s) {
        return s == null ? "" : s;
    }

    static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
