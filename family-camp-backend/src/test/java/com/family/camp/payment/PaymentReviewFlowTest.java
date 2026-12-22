package com.family.camp.payment;

import static com.family.camp.support.AdminTestSupport.as;
import static com.family.camp.support.AdminTestSupport.xsrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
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

import com.family.camp.admin.AdminUser;
import com.family.camp.common.ratelimit.RateLimiter;
import com.family.camp.inventory.HoldService;
import com.family.camp.payment.RazorpayGateway.ProviderPayment;
import com.family.camp.support.AdminTestSupport;
import com.family.camp.support.BookingDbSupport;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Payment review queue end to end: cases raised by the checkout callback, the Razorpay webhook and the
 * reconciliation job, then resolved by an admin (D10, A9b, B4, A12). Razorpay is mocked and is never asked to
 * refund anything.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIf("com.family.camp.FamilyCampBackendApplicationTests#databaseConfigured")
class PaymentReviewFlowTest {

    static final String KEY_SECRET = "test-key-secret";
    static final String WEBHOOK_SECRET = "test-webhook-secret";
    static final String ALL_DATES = "[\"2027-01-15\",\"2027-01-16\",\"2027-01-17\"]";
    static final String BOTH_NIGHTS = "[\"2027-01-15\",\"2027-01-16\"]";
    static final String REVIEWS = "/api/v1/admin/payment-reviews";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired RateLimiter rateLimiter;
    @Autowired HoldService holdService;
    @Autowired PaymentReconciliationJob reconciliation;
    @Autowired AdminTestSupport admins;
    @Autowired ObjectMapper json;
    @MockitoBean RazorpayGateway gateway;

    BookingDbSupport db;
    AdminUser admin;
    final AtomicInteger orderSeq = new AtomicInteger();

    @BeforeEach
    void setUp() {
        rateLimiter.clear();
        db = new BookingDbSupport(jdbcTemplate);
        db.openRegistration();
        db.setPoolTotals(5);
        admin = admins.createAdmin("review-" + UUID.randomUUID().toString().substring(0, 8));
        when(gateway.createOrder(anyLong(), anyString(), anyString(), any()))
                .thenAnswer(inv -> "order_R" + orderSeq.incrementAndGet());
    }

    @AfterEach
    void tearDown() {
        db.restore(); // refunds, collections and notifications reference the admin
        jdbcTemplate.update("DELETE FROM audit_log WHERE admin_user_id = ?", admin.getId());
        jdbcTemplate.update("DELETE FROM admin_user WHERE id = ?", admin.getId());
    }

    // ------------------------------------------------------------------ helpers

    /** Adult BED 2 nights + child MAT (women's dorm) 1 night: payable 60000 paise. */
    static String familyBooking() {
        String adult = "{\"fullName\":\"Adult Bed\",\"age\":30,\"gender\":\"MALE\",\"churchName\":\"MGH\",\"place\":\"Madurai\","
                + "\"attendanceDates\":" + ALL_DATES + ",\"accommodationType\":\"BED\",\"accommodationNights\":" + BOTH_NIGHTS + "}";
        String child = "{\"fullName\":\"Child Mat\",\"age\":8,\"gender\":\"MALE\",\"churchName\":\"MGH\",\"place\":\"Madurai\","
                + "\"attendanceDates\":" + ALL_DATES + ",\"accommodationType\":\"MAT\",\"accommodationNights\":[\"2027-01-15\"],"
                + "\"matDormitory\":\"FEMALE\"}";
        return "{\"primaryMobile\":\"98765 43210\",\"confirmMobile\":\"+919876543210\",\"email\":\"family@example.com\","
                + "\"preferredLanguage\":\"en\",\"termsAccepted\":true,\"participants\":[" + adult + "," + child + "]}";
    }

    /** Creates a booking, lets its hold lapse and removes the 16 Jan bed so a late payment cannot re-reserve. */
    String[] lapsedBookingWithoutPlaces() throws Exception {
        String res = mvc.perform(post("/api/v1/public/bookings").contentType(MediaType.APPLICATION_JSON)
                .content(familyBooking()).header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode data = json.readTree(res).path("data");
        db.ageHolds();
        holdService.sweepExpiredHolds();
        db.setPoolTotal("2027-01-16", "BED", "FAMILY", 0);
        return new String[] { data.path("bookingReference").asString(), data.path("razorpay").path("orderId").asString() };
    }

    ResultActions callback(String reference, String orderId, String paymentId) throws Exception {
        when(gateway.fetchPayment(paymentId)).thenReturn(
                new ProviderPayment(paymentId, orderId, "captured", 60000, "INR", "upi", null, null));
        String body = "{\"bookingReference\":\"" + reference + "\",\"razorpayOrderId\":\"" + orderId
                + "\",\"razorpayPaymentId\":\"" + paymentId + "\",\"razorpaySignature\":\""
                + hmac(KEY_SECRET, orderId + "|" + paymentId) + "\"}";
        return mvc.perform(post("/api/v1/public/payments/razorpay/verify").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    void webhookCapture(String paymentId, String orderId, String eventId) throws Exception {
        String body = "{\"entity\":\"event\",\"event\":\"payment.captured\",\"payload\":{\"payment\":{\"entity\":{\"id\":\""
                + paymentId + "\",\"order_id\":\"" + orderId
                + "\",\"status\":\"captured\",\"amount\":60000,\"currency\":\"INR\",\"method\":\"upi\"}}}}";
        mvc.perform(post("/api/v1/webhooks/razorpay").contentType(MediaType.APPLICATION_JSON).content(body)
                .header("X-Razorpay-Signature", hmac(WEBHOOK_SECRET, body)).header("X-Razorpay-Event-Id", eventId))
                .andExpect(status().isOk());
    }

    static String hmac(String secret, String data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
    }

    JsonNode getData(String url) throws Exception {
        String res = mvc.perform(get(url).with(as(admin))).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString();
        return json.readTree(res).path("data");
    }

    ResultActions postJson(String url, String body) throws Exception {
        return mvc.perform(post(url).with(as(admin)).with(xsrf()).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    long onlyCaseId(String reason) {
        return jdbcTemplate.queryForObject("SELECT id FROM payment_review_case WHERE reason = ?", Long.class, reason);
    }

    int version(long caseId) {
        return jdbcTemplate.queryForObject("SELECT version FROM payment_review_case WHERE id = ?", Integer.class, caseId);
    }

    String resolveBody(String resolution, String note, long caseId, String refund) {
        return "{\"resolution\":\"" + resolution + "\",\"note\":" + (note == null ? "null" : "\"" + note + "\"")
                + ",\"version\":" + version(caseId) + (refund == null ? "" : ",\"refund\":" + refund) + "}";
    }

    int integrityIssues() {
        return db.count("SELECT COUNT(*) FROM v_integrity_exceptions");
    }

    // ------------------------------------------------------------------ late payment (callback)

    @Test
    void latePaymentFromCallbackIsQueuedAndAccommodationIsProvidedOnlyWhenFree() throws Exception {
        String[] b = lapsedBookingWithoutPlaces();
        callback(b[0], b[1], "pay_CB").andExpect(jsonPath("$.data.result").value("PAYMENT_REVIEW"));
        long caseId = onlyCaseId("LATE_PAYMENT_NO_INVENTORY");

        JsonNode page = getData(REVIEWS);
        assertThat(page.path("openCount").asInt()).isEqualTo(1);
        assertThat(page.path("items").get(0).path("bookingReference").asString()).isEqualTo(b[0]);
        assertThat(page.path("items").get(0).path("amountPaise").asLong()).isEqualTo(60000);
        assertThat(getData("/api/v1/admin/notifications/counts").path("unread").asInt()).isEqualTo(1);

        JsonNode detail = getData(REVIEWS + "/" + caseId);
        assertThat(detail.path("payment").path("providerPaymentId").asString()).isEqualTo("pay_CB");
        assertThat(detail.path("payment").path("verifiedVia").asString()).isEqualTo("CHECKOUT_CALLBACK");
        assertThat(detail.path("accommodationAvailable").asBoolean()).isFalse();
        assertThat(detail.path("accommodation")).hasSize(3);
        assertThat(detail.path("allowedResolutions").toString())
                .contains("ACCOMMODATION_PROVIDED", "CONFIRMED_WITHOUT_ACCOMMODATION", "REFUND_RECORDED")
                .doesNotContain("NO_ACTION_REQUIRED");

        // No place on 16 Jan: never overbook.
        postJson(REVIEWS + "/" + caseId + "/resolve", resolveBody("ACCOMMODATION_PROVIDED", "Family asked", caseId, null))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("INVENTORY_UNAVAILABLE"));
        assertThat(db.string("SELECT status FROM payment_review_case")).isEqualTo("OPEN");
        assertThat(db.pool("2027-01-15", "BED", "FAMILY")).containsExactly(0, 0, 5);

        // A stale version is refused.
        postJson(REVIEWS + "/" + caseId + "/resolve", "{\"resolution\":\"ACCOMMODATION_PROVIDED\",\"note\":\"x\",\"version\":99}")
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("CONCURRENT_MODIFICATION"));

        // A bed is freed up for 16 Jan: now all three nights fit.
        db.setPoolTotal("2027-01-16", "BED", "FAMILY", 1);
        postJson(REVIEWS + "/" + caseId + "/resolve", resolveBody("ACCOMMODATION_PROVIDED", "Bed released by organiser", caseId, null))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("RESOLVED"))
                .andExpect(jsonPath("$.data.booking.bookingStatus").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.allowedResolutions.length()").value(0));
        assertThat(db.count("SELECT COUNT(*) FROM participant_accommodation_night WHERE status = 'CONFIRMED'")).isEqualTo(3);
        assertThat(db.pool("2027-01-16", "BED", "FAMILY")).containsExactly(0, 1, 0);
        assertThat(db.pool("2027-01-15", "MAT", "FEMALE")).containsExactly(0, 1, 4);
        assertThat(db.string("SELECT status FROM admin_notification")).isEqualTo("RESOLVED");
        assertThat(db.count("SELECT COUNT(*) FROM email_outbox WHERE template_code IN ('BOOKING_CONFIRMATION','PAYMENT_RECEIPT')")).isEqualTo(2);
        assertThat(db.count("SELECT COUNT(*) FROM audit_log WHERE action = 'PAYMENT_REVIEW_RESOLVED' AND admin_user_id = ? "
                + "AND reason = 'Bed released by organiser'", admin.getId())).isEqualTo(1);
        assertThat(integrityIssues()).isZero();

        // Resolving twice is refused.
        postJson(REVIEWS + "/" + caseId + "/resolve", resolveBody("REFUND_RECORDED", "again", caseId, null))
                .andExpect(status().isConflict());
        verify(gateway, never()).fetchOrderPayments(anyString());
    }

    // ------------------------------------------------------------------ late payment (webhook)

    @Test
    void latePaymentFromWebhookCanBeConfirmedWithoutAccommodationAndTheRefundIsOnlyRecorded() throws Exception {
        String[] b = lapsedBookingWithoutPlaces();
        webhookCapture("pay_WH", b[1], "evt_late");
        assertThat(db.string("SELECT CONCAT(booking_status, '/', payment_status) FROM booking")).isEqualTo("PAYMENT_REVIEW/PAID");
        long caseId = onlyCaseId("LATE_PAYMENT_NO_INVENTORY");
        long registration = jdbcTemplate.queryForObject("SELECT registration_total_paise FROM booking", Long.class);
        long accommodationNet = 60000 - registration;
        assertThat(getData(REVIEWS + "/" + caseId).path("accommodationNetPaise").asLong()).isEqualTo(accommodationNet);

        // Refund must equal the difference; a note is mandatory.
        postJson(REVIEWS + "/" + caseId + "/resolve", resolveBody("CONFIRMED_WITHOUT_ACCOMMODATION", null, caseId, null))
                .andExpect(status().isBadRequest());
        postJson(REVIEWS + "/" + caseId + "/resolve", resolveBody("CONFIRMED_WITHOUT_ACCOMMODATION", "Family will stay outside",
                caseId, "{\"amountPaise\":100,\"method\":\"UPI\",\"status\":\"PENDING\"}"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.fieldErrors['refund.amountPaise']").exists());

        String refund = "{\"amountPaise\":" + accommodationNet + ",\"method\":\"UPI\",\"status\":\"PENDING\"}";
        postJson(REVIEWS + "/" + caseId + "/resolve", resolveBody("CONFIRMED_WITHOUT_ACCOMMODATION", "Family will stay outside", caseId, refund))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.booking.bookingStatus").value("CONFIRMED"))
                .andExpect(jsonPath("$.data.booking.payablePaise").value(registration))
                .andExpect(jsonPath("$.data.refunds[0].status").value("PENDING"));

        assertThat(db.count("SELECT COUNT(*) FROM participant_accommodation_night WHERE status = 'CANCELLED'")).isEqualTo(3);
        assertThat(db.count("SELECT COUNT(*) FROM participant WHERE accommodation_type IS NOT NULL OR mat_dormitory IS NOT NULL")).isZero();
        assertThat(db.string("SELECT CONCAT(current_price_revision, '/', payable_total_paise) FROM booking")).isEqualTo("2/" + registration);
        assertThat(db.string("SELECT CONCAT(reason_code, '/', payable_total_paise) FROM booking_price_snapshot WHERE revision_no = 2"))
                .isEqualTo("ADMIN_MODIFICATION/" + registration);
        assertThat(db.count("SELECT COUNT(*) FROM charge_line l JOIN participant_charge c ON c.id = l.participant_charge_id "
                + "JOIN booking_price_snapshot s ON s.id = c.snapshot_id WHERE s.revision_no = 2 AND l.line_type = 'ACCOMMODATION'")).isZero();
        assertThat(db.string("SELECT CONCAT(modification_type, '/', settlement_status, '/', difference_paise) FROM booking_modification"))
                .isEqualTo("PAYMENT_REVIEW_RESOLUTION/PENDING_REFUND/" + (-accommodationNet));
        assertThat(db.pool("2027-01-15", "BED", "FAMILY")).containsExactly(0, 0, 5);
        assertThat(db.string("SELECT payment_status FROM booking")).isEqualTo("PAID"); // pending refund changes nothing yet
        assertThat(db.count("SELECT balance_paise FROM v_booking_financials")).isEqualTo((int) -accommodationNet);
        assertThat(integrityIssues()).isZero();

        // The refund is executed outside the app, then marked processed.
        long refundId = jdbcTemplate.queryForObject("SELECT id FROM refund_record", Long.class);
        postJson("/api/v1/admin/refunds/" + refundId + "/mark-processed",
                "{\"version\":0,\"reference\":\"UPI-REF-1\",\"processedAt\":\"2026-12-22T10:00:00\",\"reason\":\"Sent by UPI\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.status").value("PROCESSED"));
        assertThat(db.string("SELECT settlement_status FROM booking_modification")).isEqualTo("SETTLED");
        assertThat(db.string("SELECT payment_status FROM booking")).isEqualTo("PARTIALLY_REFUNDED");
        assertThat(db.count("SELECT balance_paise FROM v_booking_financials")).isZero();
        assertThat(db.count("SELECT COUNT(*) FROM audit_log WHERE action IN ('PAYMENT_REVIEW_RESOLVED','REFUND_RECORDED','REFUND_PROCESSED') "
                + "AND admin_user_id = ?", admin.getId())).isEqualTo(3);
        assertThat(db.string("SELECT first_verified_via FROM payment_transaction WHERE provider_payment_id = 'pay_WH'"))
                .isEqualTo("WEBHOOK");
        verify(gateway, never()).fetchOrderPayments(anyString());
    }

    // ------------------------------------------------------------------ late payment (reconciliation) + B4

    @Test
    void latePaymentFoundByReconciliationCanBeRefundedAndAPaymentOnTheCancelledBookingIsQueued() throws Exception {
        String[] b = lapsedBookingWithoutPlaces();
        when(gateway.fetchOrderPayments(b[1])).thenReturn(List.of(
                new ProviderPayment("pay_RC", b[1], "captured", 60000, "INR", "upi", null, null)));
        db.ageOrders();
        reconciliation.run();
        assertThat(db.string("SELECT outcome FROM payment_reconciliation_log")).isEqualTo("EXCEPTION_RAISED");
        long caseId = onlyCaseId("LATE_PAYMENT_NO_INVENTORY");
        assertThat(getData(REVIEWS + "/" + caseId).path("payment").path("verifiedVia").asString()).isEqualTo("RECONCILIATION");

        postJson(REVIEWS + "/" + caseId + "/resolve", resolveBody("REFUND_RECORDED", "Family cancelled", caseId, null))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.fieldErrors.refund").exists());
        postJson(REVIEWS + "/" + caseId + "/resolve", resolveBody("REFUND_RECORDED", "Family cancelled", caseId,
                "{\"amountPaise\":60001,\"method\":\"RAZORPAY_DASHBOARD\",\"status\":\"PROCESSED\",\"processedAt\":\"2026-12-22T09:00:00\"}"))
                .andExpect(status().isBadRequest());
        postJson(REVIEWS + "/" + caseId + "/resolve", resolveBody("REFUND_RECORDED", "Family cancelled", caseId,
                "{\"amountPaise\":60000,\"method\":\"RAZORPAY_DASHBOARD\",\"reference\":\"rfnd_1\",\"status\":\"PROCESSED\","
                        + "\"processedAt\":\"2026-12-22T09:00:00\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.booking.bookingStatus").value("CANCELLED"))
                .andExpect(jsonPath("$.data.booking.paymentStatus").value("REFUNDED"));
        assertThat(db.count("SELECT COUNT(*) FROM participant_accommodation_night WHERE status = 'CANCELLED'")).isEqualTo(3);
        assertThat(db.count("SELECT balance_paise FROM v_booking_financials")).isZero();
        assertThat(integrityIssues()).isZero();

        // B4: a further capture for the cancelled booking (webhook) goes to manual review.
        webhookCapture("pay_LATE2", b[1], "evt_b4");
        long b4 = onlyCaseId("CANCELLED_BOOKING_PAYMENT");
        JsonNode detail = getData(REVIEWS + "/" + b4);
        assertThat(detail.path("allowedResolutions").toString()).contains("REFUND_RECORDED", "NO_ACTION_REQUIRED")
                .doesNotContain("ACCOMMODATION_PROVIDED");
        assertThat(detail.path("maxRefundPaise").asLong()).isEqualTo(60000);
        assertThat(getData(REVIEWS + "?status=OPEN").path("openCount").asInt()).isEqualTo(1);
        assertThat(getData(REVIEWS + "?status=ALL").path("total").asInt()).isEqualTo(2);
    }

    // ------------------------------------------------------------------ duplicate payment

    @Test
    void duplicatePaymentFromWebhookIsRefundedWithoutChangingThePaidBooking() throws Exception {
        String res = mvc.perform(post("/api/v1/public/bookings").contentType(MediaType.APPLICATION_JSON)
                .content(familyBooking()).header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode data = json.readTree(res).path("data");
        String ref = data.path("bookingReference").asString();
        String orderId = data.path("razorpay").path("orderId").asString();
        callback(ref, orderId, "pay_A").andExpect(jsonPath("$.data.result").value("CONFIRMED"));
        webhookCapture("pay_B", orderId, "evt_dup");
        long caseId = onlyCaseId("DUPLICATE_PAYMENT");
        assertThat(db.string("SELECT notification_type FROM admin_notification WHERE status = 'OPEN'")).isEqualTo("DUPLICATE_PAYMENT");

        postJson(REVIEWS + "/" + caseId + "/resolve", resolveBody("ACCOMMODATION_PROVIDED", "no", caseId, null))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("INVALID_STATE_TRANSITION"));
        postJson(REVIEWS + "/" + caseId + "/resolve", resolveBody("NO_ACTION_REQUIRED", "x", caseId,
                "{\"amountPaise\":100,\"method\":\"UPI\",\"status\":\"PENDING\"}")).andExpect(status().isBadRequest());

        postJson(REVIEWS + "/" + caseId + "/resolve", resolveBody("REFUND_RECORDED", "Paid twice by mistake", caseId,
                "{\"amountPaise\":60000,\"method\":\"RAZORPAY_DASHBOARD\",\"status\":\"PROCESSED\",\"processedAt\":\"2026-12-22T09:30:00\"}"))
                .andExpect(status().isOk());
        assertThat(db.string("SELECT CONCAT(booking_status, '/', payment_status) FROM booking")).isEqualTo("CONFIRMED/PAID");
        assertThat(db.count("SELECT balance_paise FROM v_booking_financials")).isZero();
        assertThat(db.string("SELECT status FROM admin_notification WHERE notification_type = 'DUPLICATE_PAYMENT'")).isEqualTo("RESOLVED");
        assertThat(db.count("SELECT COUNT(*) FROM payment_transaction WHERE status = 'CAPTURED'")).isEqualTo(2); // Razorpay rows untouched
        assertThat(getData("/api/v1/admin/bookings/" + ref).path("refunds")).hasSize(1);
    }

    // ------------------------------------------------------------------ notifications

    @Test
    void unmatchedPaymentNotificationHasReadStateAndIsResolvedWithAnAuditedReason() throws Exception {
        webhookCapture("pay_UNK", "order_UNKNOWN", "evt_unk");
        JsonNode list = getData("/api/v1/admin/notifications?filter=unread");
        assertThat(list.path("unread").asInt()).isEqualTo(1);
        JsonNode n = list.path("items").get(0);
        assertThat(n.path("type").asString()).isEqualTo("UNMATCHED_PAYMENT");
        assertThat(n.path("read").asBoolean()).isFalse();
        long id = n.path("id").asLong();

        postJson("/api/v1/admin/notifications/" + id + "/read", "").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.unread").value(0));
        assertThat(db.string("SELECT status FROM admin_notification")).isEqualTo("ACKNOWLEDGED");
        postJson("/api/v1/admin/notifications/" + id + "/unread", "").andExpect(jsonPath("$.data.unread").value(1));
        postJson("/api/v1/admin/notifications/read-all", "").andExpect(jsonPath("$.data.marked").value(1));

        postJson("/api/v1/admin/notifications/" + id + "/resolve", "{\"reason\":\"\"}").andExpect(status().isBadRequest());
        postJson("/api/v1/admin/notifications/" + id + "/resolve", "{\"reason\":\"Test payment, refunded in dashboard\"}")
                .andExpect(status().isOk());
        assertThat(db.string("SELECT status FROM admin_notification")).isEqualTo("RESOLVED");
        assertThat(db.count("SELECT COUNT(*) FROM audit_log WHERE action = 'NOTIFICATION_RESOLVED' AND admin_user_id = ?",
                admin.getId())).isEqualTo(1);
        assertThat(getData("/api/v1/admin/notifications").path("total").asInt()).isZero(); // default = not resolved

        // A notification about a payment with an open review case is closed through the case.
        String[] b = lapsedBookingWithoutPlaces();
        callback(b[0], b[1], "pay_N").andExpect(status().isOk());
        long linked = jdbcTemplate.queryForObject("SELECT id FROM admin_notification WHERE notification_type = 'LATE_PAYMENT_REVIEW'", Long.class);
        postJson("/api/v1/admin/notifications/" + linked + "/resolve", "{\"reason\":\"skip\"}")
                .andExpect(status().isConflict());
        assertThat(getData("/api/v1/admin/notifications").path("items").get(0).path("reviewCaseOpen").asBoolean()).isTrue();
    }

    @Test
    void adminEndpointsNeedAnAdminSession() throws Exception {
        mvc.perform(get(REVIEWS)).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/admin/notifications/counts")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/admin/refunds/1/mark-processed").with(as(admin)).contentType(MediaType.APPLICATION_JSON)
                .content("{}")).andExpect(status().isForbidden()); // no CSRF token
    }

    // ------------------------------------------------------------------ manual collections (A12)

    @Test
    void manualCollectionIsRecordedAgainstAPaidBookingAndCountsInTheBalance() throws Exception {
        String res = mvc.perform(post("/api/v1/public/bookings").contentType(MediaType.APPLICATION_JSON)
                .content(familyBooking()).header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        JsonNode data = json.readTree(res).path("data");
        String ref = data.path("bookingReference").asString();
        String url = "/api/v1/admin/bookings/" + ref + "/manual-collections";
        String body = "{\"amountPaise\":15000,\"method\":\"CASH\",\"reference\":\"Receipt 12\","
                + "\"receivedAt\":\"2026-12-22T11:15:00\",\"note\":\"Extra night collected at the desk\"}";

        postJson(url, body).andExpect(status().isConflict()); // unpaid booking
        callback(ref, data.path("razorpay").path("orderId").asString(), "pay_M").andExpect(status().isOk());

        postJson(url, body.replace("2026-12-22T11:15:00", "2030-01-01T00:00:00")).andExpect(status().isBadRequest());
        postJson(url, body.replace("CASH", "CHEQUE")).andExpect(status().isBadRequest());
        postJson(url, body).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.amountPaise").value(15000))
                .andExpect(jsonPath("$.data.method").value("CASH"))
                .andExpect(jsonPath("$.data.receivedAt").value("2026-12-22T11:15:00+05:30"));

        JsonNode detail = getData("/api/v1/admin/bookings/" + ref);
        assertThat(detail.path("manualCollections")).hasSize(1);
        assertThat(detail.path("financials").path("manualCollected").asLong()).isEqualTo(15000);
        assertThat(detail.path("financials").path("balance").asLong()).isEqualTo(-15000);
        assertThat(db.count("SELECT COUNT(*) FROM payment_transaction")).isEqualTo(1);
        assertThat(db.count("SELECT COUNT(*) FROM audit_log WHERE action = 'MANUAL_COLLECTION_RECORDED' AND admin_user_id = ?",
                admin.getId())).isEqualTo(1);
    }
}
