package com.family.camp.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;
import com.family.camp.common.ratelimit.RateLimiter;
import com.family.camp.inventory.HoldService;
import com.family.camp.payment.PaymentReconciliationJob;
import com.family.camp.payment.RazorpayGateway;
import com.family.camp.payment.RazorpayGateway.PaymentProviderException;
import com.family.camp.payment.RazorpayGateway.ProviderPayment;
import com.family.camp.support.BookingDbSupport;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Booking creation, holds and payment application against MySQL with committed transactions (docs/17 §7).
 * Razorpay is mocked; signatures use the fake test secrets from application-test.properties.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIf("com.family.camp.FamilyCampBackendApplicationTests#databaseConfigured")
class CheckoutFlowTest {

    static final String KEY_SECRET = "test-key-secret";
    static final String WEBHOOK_SECRET = "test-webhook-secret";
    static final String ALL_DATES = "[\"2027-01-15\",\"2027-01-16\",\"2027-01-17\"]";
    static final String BOTH_NIGHTS = "[\"2027-01-15\",\"2027-01-16\"]";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired RateLimiter rateLimiter;
    @Autowired HoldService holdService;
    @Autowired CheckoutService checkoutService;
    @Autowired PaymentReconciliationJob reconciliation;
    @Autowired ObjectMapper json;
    @MockitoBean RazorpayGateway gateway;

    BookingDbSupport db;
    final AtomicInteger orderSeq = new AtomicInteger();

    @BeforeEach
    void setUp() {
        rateLimiter.clear();
        db = new BookingDbSupport(jdbcTemplate);
        db.openRegistration();
        when(gateway.createOrder(anyLong(), anyString(), anyString(), any()))
                .thenAnswer(inv -> "order_T" + orderSeq.incrementAndGet());
    }

    @AfterEach
    void tearDown() {
        db.restore();
    }

    // ------------------------------------------------------------------ helpers

    static String participant(String name, int age, String gender, String type, String dorm, String nights) {
        return "{\"fullName\":\"" + name + "\",\"age\":" + age + ",\"gender\":\"" + gender + "\",\"churchName\":\"MGH\","
                + "\"place\":\"Madurai\",\"attendanceDates\":" + ALL_DATES
                + (type == null ? "" : ",\"accommodationType\":\"" + type + "\",\"accommodationNights\":" + nights)
                + (dorm == null ? "" : ",\"matDormitory\":\"" + dorm + "\"") + "}";
    }

    /** Adult BED 2 nights + child MAT (women's dorm) 1 night: payable 600.00 (60000 paise). */
    static String familyBooking() {
        return booking(participant("Adult Bed", 30, "MALE", "BED", null, BOTH_NIGHTS),
                participant("Child Mat", 8, "MALE", "MAT", "FEMALE", "[\"2027-01-15\"]"));
    }

    static String booking(String... participants) {
        return "{\"primaryMobile\":\"98765 43210\",\"confirmMobile\":\"+919876543210\",\"email\":\"family@example.com\","
                + "\"preferredLanguage\":\"en\",\"termsAccepted\":true,\"participants\":[" + String.join(",", participants) + "]}";
    }

    ResultActions create(String body, String key) throws Exception {
        var req = post("/api/v1/public/bookings").contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(key == null ? req : req.header("Idempotency-Key", key));
    }

    JsonNode createOk(String body) throws Exception {
        String res = create(body, UUID.randomUUID().toString()).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        return json.readTree(res).path("data");
    }

    ResultActions verifyPayment(String reference, String orderId, String paymentId) throws Exception {
        return verifyPayment(reference, orderId, paymentId, hmac(KEY_SECRET, orderId + "|" + paymentId));
    }

    ResultActions verifyPayment(String reference, String orderId, String paymentId, String signature) throws Exception {
        String body = "{\"bookingReference\":\"" + reference + "\",\"razorpayOrderId\":\"" + orderId
                + "\",\"razorpayPaymentId\":\"" + paymentId + "\",\"razorpaySignature\":\"" + signature + "\"}";
        return mvc.perform(post("/api/v1/public/payments/razorpay/verify").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    void providerHas(String paymentId, String orderId, String status, long amount) {
        when(gateway.fetchPayment(paymentId)).thenReturn(
                new ProviderPayment(paymentId, orderId, status, amount, "INR", "upi", null, null));
    }

    static String hmac(String secret, String data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
    }

    // ------------------------------------------------------------------ creation and holds

    @Test
    void createsBookingWithSnapshotHoldAndRazorpayOrder() throws Exception {
        db.setPoolTotals(5);
        JsonNode data = createOk(familyBooking());

        String ref = data.path("bookingReference").asString();
        assertThat(ref).matches("FC27-[2-9A-HJKMNP-Z]{6}");
        assertThat(data.path("bookingStatus").asString()).isEqualTo("PENDING_PAYMENT");
        assertThat(data.path("paymentStatus").asString()).isEqualTo("PENDING");
        assertThat(data.path("amount").asLong()).isEqualTo(60000);
        assertThat(data.path("inventoryHoldExpiresAt").asString()).endsWith("+05:30");
        assertThat(data.path("razorpay").path("keyId").asString()).isEqualTo("rzp_test_dummykey");
        assertThat(data.path("razorpay").path("orderId").asString()).isEqualTo("order_T1");
        verify(gateway).createOrder(60000, "INR", ref + "-1", java.util.Map.of("bookingReference", ref));

        assertThat(db.string("SELECT primary_mobile FROM booking")).isEqualTo("+919876543210");
        assertThat(db.count("SELECT COUNT(*) FROM participant")).isEqualTo(2);
        assertThat(db.count("SELECT COUNT(*) FROM participant_attendance")).isEqualTo(6);
        assertThat(db.count("SELECT COUNT(*) FROM participant_accommodation_night WHERE status = 'PENDING'")).isEqualTo(3);
        assertThat(db.count("SELECT COUNT(*) FROM booking_price_snapshot WHERE revision_no = 1 AND payable_total_paise = 60000")).isEqualTo(1);
        assertThat(db.count("SELECT COUNT(*) FROM participant_charge")).isEqualTo(2);
        assertThat(db.count("SELECT COUNT(*) FROM charge_line")).isEqualTo(5);
        assertThat(db.count("SELECT COUNT(*) FROM accommodation_hold WHERE status = 'ACTIVE'")).isEqualTo(1);
        assertThat(db.count("SELECT COUNT(*) FROM accommodation_hold_item")).isEqualTo(3);
        assertThat(db.count("SELECT COUNT(*) FROM payment_order WHERE status = 'CREATED' AND amount_paise = 60000 "
                + "AND provider_order_id = 'order_T1' AND accommodation_hold_id IS NOT NULL")).isEqualTo(1);
        assertThat(db.count("SELECT COUNT(*) FROM idempotency_record WHERE booking_id IS NOT NULL")).isEqualTo(1);
        assertThat(db.pool("2027-01-15", "BED", "FAMILY")).containsExactly(1, 0, 4);
        assertThat(db.pool("2027-01-16", "BED", "FAMILY")).containsExactly(1, 0, 4);
        assertThat(db.pool("2027-01-15", "MAT", "FEMALE")).containsExactly(1, 0, 4);
        assertThat(db.pool("2027-01-16", "MAT", "FEMALE")).containsExactly(0, 0, 5);
    }

    @Test
    void idempotencyKeyReplaysTheSameBookingAndRejectsADifferentBody() throws Exception {
        db.setPoolTotals(5);
        String key = UUID.randomUUID().toString();
        String first = create(familyBooking(), key).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        String second = create(familyBooking(), key).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertThat(json.readTree(second).path("data")).isEqualTo(json.readTree(first).path("data"));
        assertThat(db.count("SELECT COUNT(*) FROM booking")).isEqualTo(1);
        verify(gateway, times(1)).createOrder(anyLong(), anyString(), anyString(), any());

        create(booking(participant("Someone else", 40, "FEMALE", null, null, null)), key)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("PAYMENT_ALREADY_PROCESSED"));
    }

    @Test
    void keyAndTermsAreRequired() throws Exception {
        create(familyBooking(), null)
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fieldErrors['Idempotency-Key']").exists());
        create(familyBooking().replace("\"termsAccepted\":true", "\"termsAccepted\":false"), UUID.randomUUID().toString())
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fieldErrors.termsAccepted").exists());
        assertThat(db.count("SELECT COUNT(*) FROM booking")).isZero();
    }

    @Test
    void soldOutAccommodationRollsBackButRegistrationWithoutItStillWorks() throws Exception {
        db.setPoolTotals(0);
        create(familyBooking(), UUID.randomUUID().toString())
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("INVENTORY_UNAVAILABLE"))
                .andExpect(jsonPath("$.error.fieldErrors['accommodation[2027-01-15/BED/FAMILY]']").value("UNAVAILABLE"))
                .andExpect(jsonPath("$.error.fieldErrors['accommodation[2027-01-15/MAT/FEMALE]']").value("UNAVAILABLE"));
        assertThat(db.count("SELECT COUNT(*) FROM booking")).isZero();
        assertThat(db.count("SELECT COUNT(*) FROM idempotency_record")).isZero();
        verify(gateway, never()).createOrder(anyLong(), anyString(), anyString(), any());

        // D8: never block registration because accommodation is sold out
        JsonNode data = createOk(booking(participant("Day Only", 30, "MALE", null, null, null)));
        assertThat(data.path("inventoryHoldExpiresAt").isNull()).isTrue();
        assertThat(data.path("amount").asLong()).isEqualTo(20000);
        assertThat(data.path("razorpay").path("orderId").asString()).startsWith("order_T");
        assertThat(db.count("SELECT COUNT(*) FROM accommodation_hold")).isZero();
    }

    @Test
    void providerFailureReleasesTheHoldAndTheSameKeyStartsAFreshAttempt() throws Exception {
        db.setPoolTotals(5);
        when(gateway.createOrder(anyLong(), anyString(), anyString(), any()))
                .thenThrow(new PaymentProviderException("down", null))
                .thenReturn("order_RETRY");
        String key = UUID.randomUUID().toString();
        create(familyBooking(), key)
                .andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error.code").value("PAYMENT_PROVIDER_UNAVAILABLE"));
        assertThat(db.string("SELECT status FROM payment_order")).isEqualTo("CREATION_FAILED");
        assertThat(db.string("SELECT CONCAT(status, '/', close_reason) FROM accommodation_hold")).isEqualTo("RELEASED/ORDER_CREATION_FAILED");
        assertThat(db.pool("2027-01-15", "BED", "FAMILY")).containsExactly(0, 0, 5);
        assertThat(db.string("SELECT CONCAT(booking_status, '/', payment_status) FROM booking")).isEqualTo("PENDING_PAYMENT/NOT_INITIATED");

        create(familyBooking(), key)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.razorpay.orderId").value("order_RETRY"));
        assertThat(db.count("SELECT COUNT(*) FROM booking")).isEqualTo(1);
        assertThat(db.count("SELECT COUNT(*) FROM payment_order WHERE attempt_no = 2 AND status = 'CREATED'")).isEqualTo(1);
        assertThat(db.pool("2027-01-15", "BED", "FAMILY")).containsExactly(1, 0, 4);
    }

    @Test
    void lastPlaceGoesToExactlyOneOfTwoConcurrentCheckouts() throws Exception {
        db.setPoolTotals(5);
        db.setPoolTotal("2027-01-15", "BED", "FAMILY", 1);
        String body = booking(participant("Racer", 30, "MALE", "BED", null, "[\"2027-01-15\"]"));
        PublicBookingDtos.BookingDetails details = json.readValue(body, PublicBookingDtos.BookingDetails.class);
        ExecutorService pool = Executors.newFixedThreadPool(2);
        CountDownLatch start = new CountDownLatch(1);
        List<Future<String>> results = new ArrayList<>();
        for (int i = 0; i < 2; i++) {
            Callable<String> task = () -> {
                start.await();
                try {
                    return checkoutService.create(details, UUID.randomUUID().toString()).bookingReference();
                } catch (BusinessException e) {
                    return e.getErrorCode().name();
                }
            };
            results.add(pool.submit(task));
        }
        start.countDown();
        List<String> outcomes = new ArrayList<>();
        for (Future<String> f : results) {
            outcomes.add(f.get());
        }
        pool.shutdown();
        assertThat(outcomes).filteredOn(o -> o.startsWith("FC27-")).hasSize(1);
        assertThat(outcomes).contains(ErrorCode.INVENTORY_UNAVAILABLE.name());
        assertThat(db.pool("2027-01-15", "BED", "FAMILY")).containsExactly(1, 0, 0);
    }

    @Test
    void expirySweepReleasesLapsedHoldsExactlyOnce() throws Exception {
        db.setPoolTotals(5);
        createOk(familyBooking());
        db.ageHolds();
        assertThat(holdService.sweepExpiredHolds()).isEqualTo(1);
        assertThat(holdService.sweepExpiredHolds()).isZero();
        assertThat(db.string("SELECT CONCAT(status, '/', close_reason) FROM accommodation_hold")).isEqualTo("EXPIRED/TIMEOUT");
        assertThat(db.pool("2027-01-15", "BED", "FAMILY")).containsExactly(0, 0, 5);
        // A8: the booking stays unpaid and its nights count nothing
        assertThat(db.string("SELECT booking_status FROM booking")).isEqualTo("PENDING_PAYMENT");
        assertThat(db.count("SELECT COUNT(*) FROM participant_accommodation_night WHERE status = 'PENDING'")).isEqualTo(3);
    }

    // ------------------------------------------------------------------ payment application

    @Test
    void verifiedCapturedPaymentConfirmsAndConvertsTheHoldOnce() throws Exception {
        db.setPoolTotals(5);
        JsonNode data = createOk(familyBooking());
        String ref = data.path("bookingReference").asString();
        String orderId = data.path("razorpay").path("orderId").asString();
        providerHas("pay_A", orderId, "captured", 60000);

        for (int i = 0; i < 2; i++) { // second call is idempotent
            verifyPayment(ref, orderId, "pay_A")
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.data.result").value("CONFIRMED"))
                    .andExpect(jsonPath("$.data.bookingStatus").value("CONFIRMED"))
                    .andExpect(jsonPath("$.data.paymentStatus").value("PAID"));
        }
        assertThat(db.pool("2027-01-15", "BED", "FAMILY")).containsExactly(0, 1, 4);
        assertThat(db.pool("2027-01-16", "BED", "FAMILY")).containsExactly(0, 1, 4);
        assertThat(db.pool("2027-01-15", "MAT", "FEMALE")).containsExactly(0, 1, 4);
        assertThat(db.count("SELECT COUNT(*) FROM participant_accommodation_night WHERE status = 'CONFIRMED'")).isEqualTo(3);
        assertThat(db.string("SELECT CONCAT(status, '/', close_reason) FROM accommodation_hold")).isEqualTo("CONVERTED/PAID");
        assertThat(db.string("SELECT status FROM payment_order")).isEqualTo("PAID");
        assertThat(db.count("SELECT COUNT(*) FROM payment_transaction WHERE status = 'CAPTURED' "
                + "AND application_result = 'CONFIRMED' AND first_verified_via = 'CHECKOUT_CALLBACK'")).isEqualTo(1);
        assertThat(db.count("SELECT COUNT(*) FROM booking WHERE confirmed_at IS NOT NULL")).isEqualTo(1);
        assertThat(db.count("SELECT COUNT(*) FROM email_outbox WHERE template_code IN ('BOOKING_CONFIRMATION','PAYMENT_RECEIPT')")).isEqualTo(2);
        assertThat(db.count("SELECT COUNT(*) FROM admin_notification")).isZero();
    }

    @Test
    void forgedSignatureOrForeignOrderIsRejected() throws Exception {
        db.setPoolTotals(5);
        JsonNode data = createOk(familyBooking());
        String ref = data.path("bookingReference").asString();
        String orderId = data.path("razorpay").path("orderId").asString();
        verifyPayment(ref, orderId, "pay_X", hmac("wrong-secret", orderId + "|pay_X"))
                .andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.code").value("PAYMENT_AMOUNT_MISMATCH"));
        verifyPayment("FC27-ZZZZZZ", orderId, "pay_X")
                .andExpect(status().isUnprocessableContent());
        verify(gateway, never()).fetchPayment(anyString());
        assertThat(db.string("SELECT booking_status FROM booking")).isEqualTo("PENDING_PAYMENT");
    }

    @Test
    void amountMismatchIsRecordedForReviewWithoutConfirming() throws Exception {
        db.setPoolTotals(5);
        JsonNode data = createOk(familyBooking());
        String ref = data.path("bookingReference").asString();
        String orderId = data.path("razorpay").path("orderId").asString();
        providerHas("pay_M", orderId, "captured", 100);
        verifyPayment(ref, orderId, "pay_M")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.result").value("PAYMENT_REVIEW"))
                .andExpect(jsonPath("$.data.bookingStatus").value("PENDING_PAYMENT"));
        assertThat(db.string("SELECT reason FROM payment_review_case")).isEqualTo("AMOUNT_MISMATCH");
        assertThat(db.string("SELECT notification_type FROM admin_notification")).isEqualTo("PAYMENT_AMOUNT_MISMATCH");
        assertThat(db.pool("2027-01-15", "BED", "FAMILY")).containsExactly(1, 0, 4);
    }

    @Test
    void failedPaymentKeepsTheBookingRetryable() throws Exception {
        db.setPoolTotals(5);
        JsonNode data = createOk(familyBooking());
        String ref = data.path("bookingReference").asString();
        String orderId = data.path("razorpay").path("orderId").asString();
        providerHas("pay_F", orderId, "failed", 60000);
        verifyPayment(ref, orderId, "pay_F")
                .andExpect(jsonPath("$.data.result").value("PAYMENT_FAILED"))
                .andExpect(jsonPath("$.data.paymentStatus").value("FAILED"));
        assertThat(db.string("SELECT status FROM payment_order")).isEqualTo("ATTEMPTED");
        // a later capture of another payment on the same order still confirms
        providerHas("pay_G", orderId, "captured", 60000);
        verifyPayment(ref, orderId, "pay_G").andExpect(jsonPath("$.data.result").value("CONFIRMED"));
    }

    @Test
    void latePaymentReReservesWhenPlacesAreStillFree() throws Exception {
        db.setPoolTotals(5);
        JsonNode data = createOk(familyBooking());
        db.ageHolds();
        holdService.sweepExpiredHolds();
        String orderId = data.path("razorpay").path("orderId").asString();
        providerHas("pay_L", orderId, "captured", 60000);
        verifyPayment(data.path("bookingReference").asString(), orderId, "pay_L")
                .andExpect(jsonPath("$.data.result").value("CONFIRMED"));
        assertThat(db.string("SELECT application_result FROM payment_transaction")).isEqualTo("CONFIRMED_LATE_RERESERVED");
        assertThat(db.pool("2027-01-15", "BED", "FAMILY")).containsExactly(0, 1, 4);
        assertThat(db.pool("2027-01-15", "MAT", "FEMALE")).containsExactly(0, 1, 4);
    }

    @Test
    void latePaymentWithoutPlacesGoesToReviewAllOrNothing() throws Exception {
        db.setPoolTotals(5);
        JsonNode data = createOk(familyBooking());
        db.ageHolds();
        holdService.sweepExpiredHolds();
        db.setPoolTotal("2027-01-16", "BED", "FAMILY", 0); // one of three nights is gone (A9b)
        String orderId = data.path("razorpay").path("orderId").asString();
        providerHas("pay_R", orderId, "captured", 60000);
        verifyPayment(data.path("bookingReference").asString(), orderId, "pay_R")
                .andExpect(jsonPath("$.data.result").value("PAYMENT_REVIEW"))
                .andExpect(jsonPath("$.data.bookingStatus").value("PAYMENT_REVIEW"))
                .andExpect(jsonPath("$.data.paymentStatus").value("PAID"));
        assertThat(db.count("SELECT COUNT(*) FROM participant_accommodation_night WHERE status = 'PAYMENT_REVIEW'")).isEqualTo(3);
        assertThat(db.pool("2027-01-15", "BED", "FAMILY")).containsExactly(0, 0, 5); // nothing counted
        assertThat(db.string("SELECT reason FROM payment_review_case")).isEqualTo("LATE_PAYMENT_NO_INVENTORY");
        assertThat(db.string("SELECT notification_type FROM admin_notification")).isEqualTo("LATE_PAYMENT_REVIEW");
        assertThat(db.count("SELECT COUNT(*) FROM email_outbox")).isZero();
    }

    // ------------------------------------------------------------------ webhook

    @Test
    void webhookIsSignatureCheckedIdempotentAndNeverDowngradesACapture() throws Exception {
        db.setPoolTotals(5);
        JsonNode data = createOk(familyBooking());
        String orderId = data.path("razorpay").path("orderId").asString();
        String captured = webhookBody("payment.captured", "pay_W", orderId, "captured");

        postWebhook(captured, "bad-signature", "evt_1").andExpect(status().isBadRequest());
        assertThat(db.count("SELECT COUNT(*) FROM payment_webhook_event WHERE processing_status = 'REJECTED' AND payload IS NULL")).isEqualTo(1);
        assertThat(db.count("SELECT COUNT(*) FROM security_event WHERE event_type = 'WEBHOOK_SIGNATURE_INVALID'")).isEqualTo(1);
        assertThat(db.string("SELECT booking_status FROM booking")).isEqualTo("PENDING_PAYMENT");

        postWebhook(captured, hmac(WEBHOOK_SECRET, captured), "evt_1").andExpect(status().isOk());
        postWebhook(captured, hmac(WEBHOOK_SECRET, captured), "evt_1").andExpect(status().isOk()); // redelivery
        assertThat(db.string("SELECT booking_status FROM booking")).isEqualTo("CONFIRMED");
        assertThat(db.count("SELECT COUNT(*) FROM payment_webhook_event WHERE signature_valid AND processing_status = 'PROCESSED'")).isEqualTo(1);
        assertThat(db.pool("2027-01-15", "BED", "FAMILY")).containsExactly(0, 1, 4);

        String failed = webhookBody("payment.failed", "pay_W", orderId, "failed");
        postWebhook(failed, hmac(WEBHOOK_SECRET, failed), "evt_2").andExpect(status().isOk());
        assertThat(db.string("SELECT status FROM payment_transaction")).isEqualTo("CAPTURED");
        assertThat(db.string("SELECT payment_status FROM booking")).isEqualTo("PAID");
    }

    String webhookBody(String event, String paymentId, String orderId, String status) {
        return "{\"entity\":\"event\",\"event\":\"" + event + "\",\"payload\":{\"payment\":{\"entity\":{\"id\":\"" + paymentId
                + "\",\"order_id\":\"" + orderId + "\",\"status\":\"" + status
                + "\",\"amount\":60000,\"currency\":\"INR\",\"method\":\"upi\"}}}}";
    }

    ResultActions postWebhook(String body, String signature, String eventId) throws Exception {
        return mvc.perform(post("/api/v1/webhooks/razorpay").contentType(MediaType.APPLICATION_JSON).content(body)
                .header("X-Razorpay-Signature", signature).header("X-Razorpay-Event-Id", eventId));
    }

    // ------------------------------------------------------------------ retry and reconciliation

    @Test
    void retryNeedsTheRegisteredMobileFreshPlacesAndOpenRegistration() throws Exception {
        db.setPoolTotals(5);
        JsonNode data = createOk(familyBooking());
        String ref = data.path("bookingReference").asString();
        String url = "/api/v1/public/bookings/" + ref + "/payment-attempts";

        // still within the hold: the same checkout is returned, nothing new is reserved
        mvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content("{\"mobile\":\"9876543210\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.razorpay.orderId").value("order_T1"));

        db.ageHolds();
        mvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content("{\"mobile\":\"9876500000\"}"))
                .andExpect(status().isNotFound());
        mvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content("{\"mobile\":\"+91 98765 43210\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.razorpay.orderId").value("order_T2"))
                .andExpect(jsonPath("$.data.inventoryHoldExpiresAt").exists());
        assertThat(db.count("SELECT COUNT(*) FROM accommodation_hold WHERE status = 'EXPIRED'")).isEqualTo(1);
        assertThat(db.count("SELECT COUNT(*) FROM accommodation_hold WHERE status = 'ACTIVE'")).isEqualTo(1);
        assertThat(db.pool("2027-01-15", "BED", "FAMILY")).containsExactly(1, 0, 4);

        // the old order paid in another tab converts the single active hold: no double reservation
        providerHas("pay_OLD", "order_T1", "captured", 60000);
        verifyPayment(ref, "order_T1", "pay_OLD").andExpect(jsonPath("$.data.result").value("CONFIRMED"));
        assertThat(db.pool("2027-01-15", "BED", "FAMILY")).containsExactly(0, 1, 4);

        db.ageHolds();
        db.closeRegistration();
        mvc.perform(post(url).contentType(MediaType.APPLICATION_JSON).content("{\"mobile\":\"9876543210\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.bookingStatus").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.razorpay").doesNotExist());
    }

    @Test
    void retryIsRefusedAfterRegistrationCloses() throws Exception {
        db.setPoolTotals(5);
        JsonNode data = createOk(familyBooking());
        db.ageHolds();
        db.closeRegistration();
        mvc.perform(post("/api/v1/public/bookings/" + data.path("bookingReference").asString() + "/payment-attempts")
                .contentType(MediaType.APPLICATION_JSON).content("{\"mobile\":\"9876543210\"}"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("REGISTRATION_CLOSED"));
    }

    @Test
    void reconciliationAppliesACaptureThatNoCallbackReported() throws Exception {
        db.setPoolTotals(5);
        JsonNode data = createOk(familyBooking());
        String orderId = data.path("razorpay").path("orderId").asString();
        when(gateway.fetchOrderPayments(orderId)).thenReturn(List.of(
                new ProviderPayment("pay_F1", orderId, "failed", 60000, "INR", "card", "BAD_REQUEST_ERROR", "declined"),
                new ProviderPayment("pay_C1", orderId, "captured", 60000, "INR", "upi", null, null)));
        db.closeRegistration(); // confirmed after close → admin informed (A9)
        db.ageOrders();
        reconciliation.run();
        assertThat(db.string("SELECT CONCAT(booking_status, '/', payment_status) FROM booking")).isEqualTo("CONFIRMED/PAID");
        assertThat(db.count("SELECT COUNT(*) FROM payment_transaction")).isEqualTo(2);
        assertThat(db.string("SELECT outcome FROM payment_reconciliation_log")).isEqualTo("UPDATED");
        assertThat(db.string("SELECT notification_type FROM admin_notification")).isEqualTo("PAYMENT_AFTER_REGISTRATION_CLOSE");
        verify(gateway).fetchOrderPayments(eq(orderId));
    }

    // ------------------------------------------------------------------ lookup (A11)

    ResultActions lookup(String mobile) throws Exception {
        return mvc.perform(post("/api/v1/public/bookings/lookup").contentType(MediaType.APPLICATION_JSON)
                .content("{\"mobile\":\"" + mobile + "\"}"));
    }

    @Test
    void lookupShowsOnlyPaidBookingsAndApprovedFields() throws Exception {
        db.setPoolTotals(5);
        JsonNode data = createOk(familyBooking());
        lookup("9876543210").andExpect(status().isOk()).andExpect(jsonPath("$.data.bookings.length()").value(0)); // A8

        String orderId = data.path("razorpay").path("orderId").asString();
        providerHas("pay_LK", orderId, "captured", 60000);
        verifyPayment(data.path("bookingReference").asString(), orderId, "pay_LK");

        String body = lookup("+91 98765-43210")
                .andExpect(status().isOk())
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.bookings.length()").value(1))
                .andExpect(jsonPath("$.data.bookings[0].bookingStatus").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.bookings[0].paymentStatus").value("PAID"))
                .andExpect(jsonPath("$.data.bookings[0].participants[0].name").value("Adult Bed"))
                .andExpect(jsonPath("$.data.bookings[0].participants[0].church").value("MGH"))
                .andExpect(jsonPath("$.data.bookings[0].participants[0].accommodation.length()").value(2))
                .andExpect(jsonPath("$.data.bookings[0].participants[0].accommodation[0].allocationStatus").value("AWAITING_ALLOCATION"))
                .andExpect(jsonPath("$.data.bookings[0].participants[0].accommodation[0].room").doesNotExist())
                .andExpect(jsonPath("$.data.bookings[0].participants[1].accommodation[0].type").value("MAT"))
                .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain("9876543210", "example.com", "\"age\"", "gender", "MALE", "pay_LK", orderId);
        assertThat(db.count("SELECT COUNT(*) FROM security_event WHERE event_type = 'LOOKUP_NO_MATCH'")).isEqualTo(1);
        assertThat(db.count("SELECT COUNT(*) FROM security_event WHERE event_type = 'LOOKUP_MATCH' "
                + "AND subject_hash IS NOT NULL")).isEqualTo(1);

        lookup("12345").andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.fieldErrors.mobile").exists());
    }

    @Test
    void lookupIsRateLimitedPerClient() throws Exception {
        for (int i = 0; i < 10; i++) {
            lookup("9" + String.format("%09d", i)).andExpect(status().isOk());
        }
        lookup("9000000099").andExpect(status().isTooManyRequests()).andExpect(jsonPath("$.error.code").value("RATE_LIMITED"));
        assertThat(db.count("SELECT COUNT(*) FROM security_event WHERE event_type = 'LOOKUP_RATE_LIMITED'")).isEqualTo(1);
    }
}
