package com.family.camp.gift;

import static com.family.camp.support.AdminTestSupport.as;
import static com.family.camp.support.AdminTestSupport.xsrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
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
import com.family.camp.notification.EmailRenderer;
import com.family.camp.payment.RazorpayGateway;
import com.family.camp.payment.RazorpayGateway.PaymentProviderException;
import com.family.camp.payment.RazorpayGateway.ProviderPayment;
import com.family.camp.support.AdminTestSupport;
import com.family.camp.support.BookingDbSupport;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * V14 standalone gift offerings end to end: public create → Razorpay order → verify/webhook/reconciliation → receipt
 * and email; admin list, detail, refunds, report and export. The gateway is mocked; no booking is ever created.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIf("com.family.camp.FamilyCampBackendApplicationTests#databaseConfigured")
class GiftOfferingFlowTest {

    static final String KEY_SECRET = "test-key-secret";
    static final String WEBHOOK_SECRET = "test-webhook-secret";
    static final String PUBLIC = "/api/v1/public/gift-offerings";
    static final String ADMIN = "/api/v1/admin/gift-offerings";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired RateLimiter rateLimiter;
    @Autowired AdminTestSupport admins;
    @Autowired ObjectMapper json;
    @Autowired EmailRenderer renderer;
    @Autowired GiftPaymentService giftPayments;
    @MockitoBean RazorpayGateway gateway;

    BookingDbSupport db;
    AdminUser admin;
    final AtomicInteger orderSeq = new AtomicInteger();

    @BeforeEach
    void setUp() {
        rateLimiter.clear();
        db = new BookingDbSupport(jdbcTemplate);
        admin = admins.createAdmin("giftoff-" + UUID.randomUUID().toString().substring(0, 8));
        when(gateway.createOrder(anyLong(), anyString(), anyString(), any()))
                .thenAnswer(inv -> "order_S" + orderSeq.incrementAndGet());
        when(gateway.fetchOrderPayments(anyString())).thenReturn(List.of());
    }

    @AfterEach
    void tearDown() {
        db.restore();
        jdbcTemplate.update("DELETE FROM audit_log WHERE admin_user_id = ?", admin.getId());
        jdbcTemplate.update("DELETE FROM admin_user WHERE id = ?", admin.getId());
    }

    // ------------------------------------------------------------------ create and validate

    @Test
    void anonymousOfferingCreatesItsOwnOrderAndNoBooking() throws Exception {
        JsonNode o = create("{\"amountPaise\":50000}");
        String receipt = o.path("receiptNumber").asString();
        assertThat(receipt).matches("^GIFT27-[2-9A-HJKMNP-Z]{6}$");
        assertThat(o.path("accessToken").asString()).hasSize(43);
        assertThat(o.path("status").asString()).isEqualTo("PENDING");
        assertThat(o.path("amountPaise").asLong()).isEqualTo(50000);
        assertThat(o.path("razorpay").path("keyId").asString()).isEqualTo("rzp_test_dummykey");
        assertThat(o.path("razorpay").path("orderId").asString()).startsWith("order_S");
        assertThat(absent(o.path("receipt"))).isTrue();
        verify(gateway).createOrder(eq(50000L), eq("INR"), eq(receipt), any());
        assertThat(db.count("SELECT COUNT(*) FROM gift_offering WHERE receipt_number = ? AND contributor_name IS NULL "
                + "AND contributor_mobile IS NULL AND contributor_email IS NULL AND status = 'PENDING'", receipt)).isEqualTo(1);
        assertThat(db.count("SELECT COUNT(*) FROM booking")).isZero();
        assertThat(db.count("SELECT COUNT(*) FROM payment_order")).isZero();
    }

    @ParameterizedTest(name = "name={0} mobile={1} email={2}")
    @CsvSource(nullValues = "-", value = {
            "Grace Paul, -, -",
            "-, -, giver@example.com",
            "-, 98765 43210, -",
            "Grace Paul, -, giver@example.com",
            "Grace Paul, +91 9876543210, -",
            "Grace Paul, 09876543210, giver@example.com" })
    void optionalContributorDetailsAreStoredNormalised(String name, String mobile, String email) throws Exception {
        StringBuilder body = new StringBuilder("{\"amountPaise\":10000");
        if (name != null) {
            body.append(",\"contributorName\":\"  ").append(name).append("  \"");
        }
        if (mobile != null) {
            body.append(",\"contributorMobile\":\"").append(mobile).append("\"");
        }
        if (email != null) {
            body.append(",\"contributorEmail\":\"").append(email).append("\"");
        }
        String receipt = create(body.append('}').toString()).path("receiptNumber").asString();
        var row = jdbcTemplate.queryForMap("SELECT contributor_name, contributor_mobile, contributor_email FROM gift_offering "
                + "WHERE receipt_number = ?", receipt);
        assertThat(row.get("contributor_name")).isEqualTo(name);
        assertThat(row.get("contributor_mobile")).isEqualTo(mobile == null ? null : "+919876543210");
        assertThat(row.get("contributor_email")).isEqualTo(email);
    }

    @Test
    void invalidAmountsAndContactsAreRejectedByTheBackend() throws Exception {
        for (String amount : List.of("0", "-100", "50", "25.5", "\"abc\"", "null", "1000000001")) {
            createCall("{\"amountPaise\":" + amount + "}", key()).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.code").value("VALIDATION_ERROR"))
                    .andExpect(jsonPath("$.error.fieldErrors.amountPaise").exists());
        }
        createCall("{}", key()).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.fieldErrors.amountPaise").exists());
        rateLimiter.clear(); // 10 creates per minute per client; this test makes more
        // The configured ceiling itself is accepted (typo guard, not a business limit).
        assertThat(create("{\"amountPaise\":1000000000}").path("amountPaise").asLong()).isEqualTo(1000000000L);
        createCall("{\"amountPaise\":10000,\"contributorEmail\":\"not-an-email\"}", key()).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fieldErrors.contributorEmail").exists());
        createCall("{\"amountPaise\":10000,\"contributorMobile\":\"12345\"}", key()).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fieldErrors.contributorMobile").exists());
        createCall("{\"amountPaise\":10000,\"contributorName\":\"" + "x".repeat(101) + "\"}", key())
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.fieldErrors.contributorName").exists());
        rateLimiter.clear();
        // Blank optional fields are simply absent.
        String receipt = create("{\"amountPaise\":10000,\"contributorEmail\":\"  \",\"contributorName\":\"\"}")
                .path("receiptNumber").asString();
        assertThat(db.count("SELECT COUNT(*) FROM gift_offering WHERE receipt_number = ? AND contributor_email IS NULL "
                + "AND contributor_name IS NULL", receipt)).isEqualTo(1);
        createCall("{\"amountPaise\":10000}", null).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fieldErrors.Idempotency-Key").exists());
    }

    @Test
    void sameKeyReplaysAndADifferentBodyIsRefused() throws Exception {
        String k = key();
        JsonNode first = data(createCall("{\"amountPaise\":20000,\"contributorName\":\"Anna\"}", k).andExpect(status().isOk()));
        JsonNode again = data(createCall("{\"amountPaise\":20000,\"contributorName\":\"Anna\"}", k).andExpect(status().isOk()));
        assertThat(again.path("receiptNumber").asString()).isEqualTo(first.path("receiptNumber").asString());
        assertThat(again.path("accessToken").asString()).isEqualTo(first.path("accessToken").asString());
        verify(gateway, times(1)).createOrder(anyLong(), anyString(), anyString(), any());
        createCall("{\"amountPaise\":30000,\"contributorName\":\"Anna\"}", k).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("PAYMENT_ALREADY_PROCESSED"));
        assertThat(db.count("SELECT COUNT(*) FROM gift_offering")).isEqualTo(1);
    }

    @Test
    void providerOutageFailsCleanlyAndTheSameKeyRetriesTheOrder() throws Exception {
        when(gateway.createOrder(anyLong(), anyString(), anyString(), any()))
                .thenThrow(new PaymentProviderException("down", null)).thenReturn("order_RETRY");
        String k = key();
        createCall("{\"amountPaise\":15000}", k).andExpect(status().isBadGateway())
                .andExpect(jsonPath("$.error.code").value("PAYMENT_PROVIDER_UNAVAILABLE"));
        assertThat(db.string("SELECT status FROM gift_offering")).isEqualTo("CREATION_FAILED");
        JsonNode retried = data(createCall("{\"amountPaise\":15000}", k).andExpect(status().isOk()));
        assertThat(retried.path("razorpay").path("orderId").asString()).isEqualTo("order_RETRY");
        assertThat(db.count("SELECT COUNT(*) FROM gift_offering WHERE status = 'PENDING'")).isEqualTo(1);
    }

    // ------------------------------------------------------------------ payment

    @Test
    void verifiedPaymentShowsThePersistedReceiptAndQueuesOneEmail() throws Exception {
        JsonNode o = create("{\"amountPaise\":125050,\"contributorName\":\"Grace Paul\",\"contributorMobile\":\"9876543210\","
                + "\"contributorEmail\":\"grace@example.com\"}");
        String orderId = o.path("razorpay").path("orderId").asString();
        captured("pay_OK1", orderId, 125050);
        JsonNode v = data(verifyCall(o, orderId, "pay_OK1", sign(orderId, "pay_OK1")).andExpect(status().isOk()));
        assertThat(v.path("status").asString()).isEqualTo("SUCCESSFUL");
        assertThat(absent(v.path("razorpay"))).isTrue();
        JsonNode r = v.path("receipt");
        assertThat(r.path("receiptNumber").asString()).isEqualTo(o.path("receiptNumber").asString());
        assertThat(r.path("contributorName").asString()).isEqualTo("Grace Paul");
        assertThat(r.path("contributorMobile").asString()).isEqualTo("+919876543210");
        assertThat(r.path("contributorEmail").asString()).isEqualTo("grace@example.com");
        assertThat(r.path("amountPaise").asLong()).isEqualTo(125050);
        assertThat(r.path("paymentReference").asString()).isEqualTo("pay_OK1");
        assertThat(r.path("paidAt").asString()).endsWith("+05:30");

        // Duplicate verification (refresh, double tap): same result, nothing applied twice.
        data(verifyCall(o, orderId, "pay_OK1", sign(orderId, "pay_OK1")).andExpect(status().isOk()));
        assertThat(db.count("SELECT COUNT(*) FROM gift_offering_payment WHERE application_result = 'APPLIED'")).isEqualTo(1);
        assertThat(db.count("SELECT COUNT(*) FROM email_outbox WHERE template_code = 'GIFT_OFFERING_RECEIPT' "
                + "AND recipient_email = 'grace@example.com' AND booking_id IS NULL AND gift_offering_id IS NOT NULL")).isEqualTo(1);
        assertThat(db.string("SELECT verified_via FROM gift_offering")).isEqualTo("CHECKOUT_CALLBACK");

        // Receipt page refresh reads the same persisted data (and never creates anything).
        JsonNode s = lookup(o, false);
        assertThat(s.path("receipt").path("amountPaise").asLong()).isEqualTo(125050);
        assertThat(db.count("SELECT COUNT(*) FROM gift_offering")).isEqualTo(1);

        EmailRenderer.Message m = renderer.renderGiftOffering(giftId(o)).orElseThrow();
        assertThat(m.subject()).isEqualTo("Thank You for Your Gift Offering \u2013 Family Camp 2027");
        assertThat(m.text()).startsWith("Dear Grace Paul,").contains("Receipt Number: " + o.path("receiptNumber").asString())
                .contains("Offering Amount: \u20B91,250.50").contains("Payment Reference: pay_OK1")
                .contains("Payment Status: Successful").contains("God loves a cheerful giver")
                .contains("2 Corinthians 9:7 (NIV)").contains("Family Camp Organising Team\nMadurai Gospel Hall");
        assertThat(m.html()).contains("Grace Paul").doesNotContain("<script");
    }

    @Test
    void anonymousPaymentNeedsNoEmailAndGreetsGenerically() throws Exception {
        JsonNode o = create("{\"amountPaise\":10000}");
        String orderId = o.path("razorpay").path("orderId").asString();
        captured("pay_ANON", orderId, 10000);
        assertThat(data(verifyCall(o, orderId, "pay_ANON", sign(orderId, "pay_ANON"))).path("status").asString())
                .isEqualTo("SUCCESSFUL");
        assertThat(db.count("SELECT COUNT(*) FROM email_outbox")).isZero();
        assertThat(renderer.renderGiftOffering(giftId(o)).orElseThrow().text()).startsWith("Dear friend,");
    }

    @Test
    void invalidSignatureOrForeignOrderNeverMarksPaid() throws Exception {
        JsonNode o = create("{\"amountPaise\":10000}");
        String orderId = o.path("razorpay").path("orderId").asString();
        captured("pay_X", orderId, 10000);
        verifyCall(o, orderId, "pay_X", "deadbeef").andExpect(status().isUnprocessableContent())
                .andExpect(jsonPath("$.error.code").value("PAYMENT_AMOUNT_MISMATCH"));
        verifyCall(o, "order_OTHER", "pay_X", sign("order_OTHER", "pay_X")).andExpect(status().isUnprocessableContent());
        // Wrong access token: nothing is revealed.
        mvc.perform(post(PUBLIC + "/verify").contentType(MediaType.APPLICATION_JSON).content("{\"receiptNumber\":\""
                + o.path("receiptNumber").asString() + "\",\"accessToken\":\"" + "A".repeat(43) + "\",\"razorpayOrderId\":\""
                + orderId + "\",\"razorpayPaymentId\":\"pay_X\",\"razorpaySignature\":\"" + sign(orderId, "pay_X") + "\"}"))
                .andExpect(status().isNotFound());
        assertThat(db.string("SELECT status FROM gift_offering")).isEqualTo("PENDING");
        assertThat(db.count("SELECT COUNT(*) FROM gift_offering_payment")).isZero();
        verify(gateway, never()).fetchPayment(anyString());
    }

    @Test
    void webhookCapturesOnceAcrossRedeliveriesAndNeverTouchesBookings() throws Exception {
        JsonNode o = create("{\"amountPaise\":75000,\"contributorEmail\":\"w@example.com\"}");
        String orderId = o.path("razorpay").path("orderId").asString();
        String body = webhook("payment.captured", "pay_W1", orderId, "captured", 75000);
        postWebhook(body, hmac(WEBHOOK_SECRET, body), "evt_W1").andExpect(status().isOk());
        postWebhook(body, hmac(WEBHOOK_SECRET, body), "evt_W1").andExpect(status().isOk()); // same event redelivered
        postWebhook(body, hmac(WEBHOOK_SECRET, body), "evt_W2").andExpect(status().isOk()); // new event, same payment
        assertThat(db.string("SELECT status FROM gift_offering")).isEqualTo("PAID");
        assertThat(db.string("SELECT verified_via FROM gift_offering")).isEqualTo("WEBHOOK");
        assertThat(db.count("SELECT COUNT(*) FROM gift_offering_payment")).isEqualTo(1);
        assertThat(db.count("SELECT COUNT(*) FROM email_outbox WHERE template_code = 'GIFT_OFFERING_RECEIPT'")).isEqualTo(1);
        assertThat(db.count("SELECT COUNT(*) FROM payment_webhook_event WHERE processing_status = 'PROCESSED'")).isEqualTo(2);
        assertThat(db.count("SELECT COUNT(*) FROM admin_notification")).isZero(); // not an "unmatched" booking payment
        assertThat(db.count("SELECT COUNT(*) FROM payment_transaction")).isZero();
        assertThat(lookup(o, false).path("status").asString()).isEqualTo("SUCCESSFUL");

        // A forged webhook is rejected and changes nothing.
        String forged = webhook("payment.captured", "pay_W9", orderId, "captured", 75000);
        postWebhook(forged, "bad", "evt_W9").andExpect(status().isBadRequest());
        assertThat(db.count("SELECT COUNT(*) FROM gift_offering_payment")).isEqualTo(1);
    }

    @Test
    void failedThenRetriedPaymentEndsSuccessfulAndASecondCaptureIsFlagged() throws Exception {
        JsonNode o = create("{\"amountPaise\":30000}");
        String orderId = o.path("razorpay").path("orderId").asString();
        String failed = webhook("payment.failed", "pay_F1", orderId, "failed", 30000);
        postWebhook(failed, hmac(WEBHOOK_SECRET, failed), "evt_F1").andExpect(status().isOk());
        JsonNode s = lookup(o, false);
        assertThat(s.path("status").asString()).isEqualTo("FAILED");
        assertThat(s.path("razorpay").path("orderId").asString()).isEqualTo(orderId); // retry on the same order
        assertThat(absent(s.path("receipt"))).isTrue();

        String ok = webhook("payment.captured", "pay_F2", orderId, "captured", 30000);
        postWebhook(ok, hmac(WEBHOOK_SECRET, ok), "evt_F2").andExpect(status().isOk());
        assertThat(lookup(o, false).path("status").asString()).isEqualTo("SUCCESSFUL");
        // A late FAILED event for the first payment never downgrades the offering.
        postWebhook(failed, hmac(WEBHOOK_SECRET, failed), "evt_F3").andExpect(status().isOk());
        assertThat(db.string("SELECT status FROM gift_offering")).isEqualTo("PAID");

        String extra = webhook("payment.captured", "pay_F3", orderId, "captured", 30000);
        postWebhook(extra, hmac(WEBHOOK_SECRET, extra), "evt_F4").andExpect(status().isOk());
        assertThat(db.string("SELECT provider_payment_id FROM gift_offering")).isEqualTo("pay_F2");
        assertThat(db.count("SELECT COUNT(*) FROM gift_offering_payment WHERE application_result = 'DUPLICATE_PAYMENT'")).isEqualTo(1);
        assertThat(db.count("SELECT COUNT(*) FROM admin_notification WHERE notification_type = 'DUPLICATE_PAYMENT' "
                + "AND related_entity_type = 'gift_offering' AND booking_id IS NULL")).isEqualTo(1);
    }

    @Test
    void pendingAndCancelledCheckoutsStayPendingUntilRazorpayReportsACapture() throws Exception {
        JsonNode o = create("{\"amountPaise\":40000}");
        String orderId = o.path("razorpay").path("orderId").asString();
        // Checkout dismissed or still processing: nothing to verify, the offering stays payable.
        JsonNode pending = lookup(o, true);
        assertThat(pending.path("status").asString()).isEqualTo("PENDING");
        assertThat(pending.path("razorpay").path("orderId").asString()).isEqualTo(orderId);
        verify(gateway).fetchOrderPayments(orderId);

        // An amount that does not match is recorded but never counted as success.
        when(gateway.fetchOrderPayments(orderId)).thenReturn(List.of(
                new ProviderPayment("pay_P0", orderId, "captured", 100, "INR", "upi", null, null)));
        assertThat(lookup(o, true).path("status").asString()).isEqualTo("PENDING");
        assertThat(db.count("SELECT COUNT(*) FROM admin_notification WHERE notification_type = 'PAYMENT_AMOUNT_MISMATCH'")).isEqualTo(1);

        // Razorpay later reports the capture (callback lost): "check status" confirms it, once.
        when(gateway.fetchOrderPayments(orderId)).thenReturn(List.of(
                new ProviderPayment("pay_P0", orderId, "captured", 100, "INR", "upi", null, null),
                new ProviderPayment("pay_P1", orderId, "captured", 40000, "INR", "card", null, null)));
        assertThat(lookup(o, true).path("status").asString()).isEqualTo("SUCCESSFUL");
        assertThat(lookup(o, true).path("status").asString()).isEqualTo("SUCCESSFUL");
        assertThat(db.string("SELECT verified_via FROM gift_offering")).isEqualTo("RECONCILIATION");

        // Scheduled reconciliation and expiry of an abandoned offering.
        JsonNode abandoned = create("{\"amountPaise\":5000}");
        jdbcTemplate.update("UPDATE gift_offering SET created_at = UTC_TIMESTAMP(3) - INTERVAL 3 DAY WHERE receipt_number = ?",
                abandoned.path("receiptNumber").asString());
        giftPayments.reconcileOpen();
        assertThat(lookup(abandoned, false).path("status").asString()).isEqualTo("NOT_COMPLETED");
        assertThat(lookup(abandoned, false).path("razorpay").path("orderId").asString()).isNotEmpty(); // still payable
    }

    @Test
    void receiptLinksNeedTheExactToken() throws Exception {
        JsonNode o = create("{\"amountPaise\":10000}");
        for (String token : List.of("A".repeat(43), "short", o.path("accessToken").asString() + "x")) {
            mvc.perform(post(PUBLIC + "/status").contentType(MediaType.APPLICATION_JSON).content("{\"receiptNumber\":\""
                    + o.path("receiptNumber").asString() + "\",\"accessToken\":\"" + token + "\"}"))
                    .andExpect(status().isNotFound());
        }
        mvc.perform(post(PUBLIC + "/status").contentType(MediaType.APPLICATION_JSON)
                .content("{\"receiptNumber\":\"GIFT27-ZZZZZZ\",\"accessToken\":\"" + o.path("accessToken").asString() + "\"}"))
                .andExpect(status().isNotFound());
    }

    // ------------------------------------------------------------------ admin

    @Test
    void adminApisRequireAnAdminSession() throws Exception {
        mvc.perform(get(ADMIN)).andExpect(status().isUnauthorized());
        mvc.perform(get(ADMIN + "/1")).andExpect(status().isUnauthorized());
    }

    @Test
    void adminListFiltersSortsAndShowsDetails() throws Exception {
        JsonNode a = paid("{\"amountPaise\":50000,\"contributorName\":\"Anna Joseph\",\"contributorEmail\":\"anna@example.com\"}", "pay_A");
        JsonNode b = paid("{\"amountPaise\":20000,\"contributorMobile\":\"9123456789\"}", "pay_B");
        create("{\"amountPaise\":7000,\"contributorName\":\"Pending Person\"}");

        JsonNode all = adminGet(ADMIN);
        assertThat(all.path("total").asLong()).isEqualTo(3);
        assertThat(all.path("summary").path("successfulCount").asLong()).isEqualTo(2);
        assertThat(all.path("summary").path("collectedPaise").asLong()).isEqualTo(70000);
        assertThat(adminGet(ADMIN + "?q=" + a.path("receiptNumber").asString()).path("total").asLong()).isEqualTo(1);
        assertThat(adminGet(ADMIN + "?q=anna joseph").path("items").get(0).path("contributorEmail").asString())
                .isEqualTo("anna@example.com");
        assertThat(adminGet(ADMIN + "?q=anna@example").path("total").asLong()).isEqualTo(1);
        assertThat(adminGet(ADMIN + "?q=91234").path("items").get(0).path("receiptNumber").asString())
                .isEqualTo(b.path("receiptNumber").asString());
        assertThat(adminGet(ADMIN + "?status=PENDING").path("items").get(0).path("contributorName").asString())
                .isEqualTo("Pending Person");
        assertThat(adminGet(ADMIN + "?status=SUCCESSFUL").path("total").asLong()).isEqualTo(2);
        JsonNode byAmount = adminGet(ADMIN + "?sort=amount&direction=asc").path("items");
        assertThat(byAmount.get(0).path("amountPaise").asLong()).isEqualTo(7000);
        assertThat(byAmount.get(2).path("amountPaise").asLong()).isEqualTo(50000);
        assertThat(adminGet(ADMIN + "?size=2&page=1").path("items").size()).isEqualTo(1);
        assertThat(adminGet(ADMIN + "?from=2000-01-01&to=2000-01-02").path("total").asLong()).isZero();
        mvc.perform(get(ADMIN + "?status=WHATEVER").with(as(admin))).andExpect(status().isBadRequest());

        JsonNode d = adminGet(ADMIN + "/" + giftId(a));
        assertThat(d.path("status").asString()).isEqualTo("SUCCESSFUL");
        assertThat(d.path("providerOrderId").asString()).startsWith("order_S");
        assertThat(d.path("providerPaymentId").asString()).isEqualTo("pay_A");
        assertThat(d.path("verifiedVia").asString()).isEqualTo("CHECKOUT_CALLBACK");
        assertThat(d.path("payments").get(0).path("signatureVerified").asBoolean()).isTrue();
        assertThat(d.path("emails").get(0).path("status").asString()).isEqualTo("PENDING");
        assertThat(d.path("refundablePaise").asLong()).isEqualTo(50000);
        mvc.perform(get(ADMIN + "/999999").with(as(admin))).andExpect(status().isNotFound());
    }

    @Test
    void refundsAreRecordedAgainstTheRemainderAndReportsDeductThem() throws Exception {
        JsonNode a = paid("{\"amountPaise\":100000,\"contributorName\":\"Refund Me\"}", "pay_R1");
        paid("{\"amountPaise\":20000}", "pay_R2");
        create("{\"amountPaise\":9000}"); // pending
        JsonNode failedOne = create("{\"amountPaise\":8000}");
        String failedOrder = failedOne.path("razorpay").path("orderId").asString();
        String failed = webhook("payment.failed", "pay_RF", failedOrder, "failed", 8000);
        postWebhook(failed, hmac(WEBHOOK_SECRET, failed), "evt_RF").andExpect(status().isOk());
        long id = giftId(a);
        int v0 = db.count("SELECT version FROM gift_offering WHERE id = ?", id);

        refund(id, v0, 30000, "Partial refund requested").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("PARTIALLY_REFUNDED"))
                .andExpect(jsonPath("$.data.refundablePaise").value(70000));
        refund(id, v0, 1000, "stale").andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("CONCURRENT_MODIFICATION"));
        int v = db.count("SELECT version FROM gift_offering WHERE id = ?", id);
        refund(id, v, 70001, "too much").andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fieldErrors.amountPaise").exists());
        refund(id, v, 70000, "Rest refunded").andExpect(status().isOk())
                .andExpect(jsonPath("$.data.status").value("REFUNDED")).andExpect(jsonPath("$.data.refunds.length()").value(2));
        int fv = db.count("SELECT version FROM gift_offering WHERE id = ?", giftId(failedOne));
        refund(giftId(failedOne), fv, 100, "not paid").andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("INVALID_STATE_TRANSITION"));
        assertThat(db.count("SELECT COUNT(*) FROM audit_log WHERE action = 'GIFT_OFFERING_REFUND_RECORDED' AND entity_id = ?",
                String.valueOf(id))).isEqualTo(2);
        // A fully refunded offering shows no receipt publicly.
        JsonNode pub = lookup(a, false);
        assertThat(pub.path("status").asString()).isEqualTo("REFUNDED");
        assertThat(absent(pub.path("receipt"))).isTrue();

        JsonNode report = adminGet("/api/v1/admin/reports/gifts");
        assertThat(stat(report, "Successful offerings")).isEqualTo(2);
        assertThat(stat(report, "Collected")).isEqualTo(120000);
        assertThat(stat(report, "Pending offerings")).isEqualTo(1);
        assertThat(stat(report, "Failed offerings")).isEqualTo(1);
        assertThat(stat(report, "Refunded offerings")).isEqualTo(1);
        assertThat(stat(report, "Refunded amount")).isEqualTo(100000);
        assertThat(stat(report, "Net collected")).isEqualTo(20000);
        assertThat(stat(report, "Booking gift offerings")).isZero();
        assertThat(stat(report, "All gift offerings, net")).isEqualTo(20000);
        JsonNode bySource = report.path("sections").get(0);
        assertThat(bySource.path("rows").get(0).get(0).asString()).isEqualTo("Standalone gift offerings");
        assertThat(bySource.path("rows").get(1).get(0).asString()).isEqualTo("Gift offerings with bookings");
        assertThat(report.path("sections").get(1).path("rows").size()).isEqualTo(4);
        assertThat(report.path("sections").get(2).path("rows").size()).isEqualTo(2);
        JsonNode money = adminGet("/api/v1/admin/dashboard/summary").path("money");
        assertThat(money.path("standaloneGiftCount").asLong()).isEqualTo(2);
        assertThat(money.path("standaloneGiftNet").asLong()).isEqualTo(20000);
        assertThat(money.path("netCollections").asLong()).isZero(); // booking money only

        String csv = mvc.perform(get("/api/v1/admin/reports/export?report=gifts&format=csv").with(as(admin)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(csv).contains("Standalone gift offerings").contains("Refund Me").contains("Gift offerings with bookings");
        byte[] xlsx = mvc.perform(get("/api/v1/admin/reports/export?report=gifts&format=xlsx").with(as(admin)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            StringBuilder all = new StringBuilder();
            for (Sheet sheet : wb) {
                sheet.forEach(row -> row.forEach(cell -> all.append(cell.toString()).append('|')));
            }
            assertThat(all.toString()).contains("Refund Me").contains("Standalone gift offerings");
        }
    }

    // ------------------------------------------------------------------ helpers

    JsonNode paid(String body, String paymentId) throws Exception {
        JsonNode o = create(body);
        String orderId = o.path("razorpay").path("orderId").asString();
        captured(paymentId, orderId, o.path("amountPaise").asLong());
        data(verifyCall(o, orderId, paymentId, sign(orderId, paymentId)).andExpect(jsonPath("$.data.status").value("SUCCESSFUL")));
        return o;
    }

    void captured(String paymentId, String orderId, long amount) {
        when(gateway.fetchPayment(paymentId)).thenReturn(
                new ProviderPayment(paymentId, orderId, "captured", amount, "INR", "upi", null, null));
    }

    ResultActions refund(long id, int version, long amount, String reason) throws Exception {
        return mvc.perform(post(ADMIN + "/" + id + "/refunds").with(as(admin)).with(xsrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":" + version + ",\"amountPaise\":" + amount
                        + ",\"method\":\"RAZORPAY_DASHBOARD\",\"externalReference\":\"rfnd_1\",\"reason\":\"" + reason + "\"}"));
    }

    ResultActions createCall(String body, String key) throws Exception {
        var req = post(PUBLIC).contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(key == null ? req : req.header("Idempotency-Key", key));
    }

    JsonNode create(String body) throws Exception {
        return data(createCall(body, key()).andExpect(status().isOk()));
    }

    ResultActions verifyCall(JsonNode o, String orderId, String paymentId, String signature) throws Exception {
        return mvc.perform(post(PUBLIC + "/verify").contentType(MediaType.APPLICATION_JSON).content("{\"receiptNumber\":\""
                + o.path("receiptNumber").asString() + "\",\"accessToken\":\"" + o.path("accessToken").asString()
                + "\",\"razorpayOrderId\":\"" + orderId + "\",\"razorpayPaymentId\":\"" + paymentId
                + "\",\"razorpaySignature\":\"" + signature + "\"}"));
    }

    JsonNode lookup(JsonNode o, boolean refresh) throws Exception {
        return data(mvc.perform(post(PUBLIC + "/status").contentType(MediaType.APPLICATION_JSON).content("{\"receiptNumber\":\""
                + o.path("receiptNumber").asString() + "\",\"accessToken\":\"" + o.path("accessToken").asString()
                + "\",\"refresh\":" + refresh + "}")).andExpect(status().isOk()));
    }

    static String webhook(String event, String paymentId, String orderId, String status, long amount) {
        return "{\"entity\":\"event\",\"event\":\"" + event + "\",\"payload\":{\"payment\":{\"entity\":{\"id\":\"" + paymentId
                + "\",\"order_id\":\"" + orderId + "\",\"status\":\"" + status + "\",\"amount\":" + amount
                + ",\"currency\":\"INR\",\"method\":\"upi\"}}}}";
    }

    ResultActions postWebhook(String body, String signature, String eventId) throws Exception {
        return mvc.perform(post("/api/v1/webhooks/razorpay").contentType(MediaType.APPLICATION_JSON).content(body)
                .header("X-Razorpay-Signature", signature).header("X-Razorpay-Event-Id", eventId));
    }

    JsonNode adminGet(String url) throws Exception {
        return data(mvc.perform(get(url).with(as(admin))).andExpect(status().isOk()));
    }

    long giftId(JsonNode o) {
        return jdbcTemplate.queryForObject("SELECT id FROM gift_offering WHERE receipt_number = ?", Long.class,
                o.path("receiptNumber").asString());
    }

    JsonNode data(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString()).path("data");
    }

    static boolean absent(JsonNode n) {
        return n.isNull() || n.isMissingNode();
    }

    static long stat(JsonNode report, String label) {
        for (JsonNode s : report.path("stats")) {
            if (s.path("label").asString().equals(label)) {
                return s.path("value").asLong();
            }
        }
        throw new AssertionError("stat not found: " + label);
    }

    static String key() {
        return UUID.randomUUID().toString();
    }

    static String sign(String orderId, String paymentId) throws Exception {
        return hmac(KEY_SECRET, orderId + "|" + paymentId);
    }

    static String hmac(String secret, String data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
    }
}
