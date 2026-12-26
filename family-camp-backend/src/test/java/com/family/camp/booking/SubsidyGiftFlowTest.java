package com.family.camp.booking;

import static com.family.camp.support.AdminTestSupport.as;
import static com.family.camp.support.AdminTestSupport.xsrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.family.camp.admin.AdminUser;
import com.family.camp.common.ratelimit.RateLimiter;
import com.family.camp.notification.EmailOutbox;
import com.family.camp.notification.EmailRenderer;
import com.family.camp.payment.RazorpayGateway;
import com.family.camp.payment.RazorpayGateway.ProviderPayment;
import com.family.camp.support.AdminTestSupport;
import com.family.camp.support.BookingDbSupport;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * V13: voluntary full accommodation payment (subsidy opt-out) and the camp gift offering, end to end.
 * Prices are those seeded in family_camp_test: adult registration 200.00, child 100.00, bed 300.00 gross / 150.00
 * subsidy per night, mat 100.00 gross / 100.00 subsidy per night.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIf("com.family.camp.FamilyCampBackendApplicationTests#databaseConfigured")
class SubsidyGiftFlowTest {

    static final String KEY_SECRET = "test-key-secret";
    static final String WEBHOOK_SECRET = "test-webhook-secret";
    static final String ALL_DATES = "[\"2027-01-15\",\"2027-01-16\",\"2027-01-17\"]";
    static final String BOTH_NIGHTS = "[\"2027-01-15\",\"2027-01-16\"]";
    static final String BOOKINGS = "/api/v1/admin/bookings/";
    static final String OPT_OUT_THANKS = "paying the full accommodation amount without availing the MGH subsidy";
    static final String GIFT_THANKS = "Thank you for your generous gift offering of";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired RateLimiter rateLimiter;
    @Autowired AdminTestSupport admins;
    @Autowired ObjectMapper json;
    @Autowired EmailRenderer renderer;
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
        admin = admins.createAdmin("gift-" + UUID.randomUUID().toString().substring(0, 8));
        when(gateway.createOrder(anyLong(), anyString(), anyString(), any()))
                .thenAnswer(inv -> "order_G" + orderSeq.incrementAndGet());
    }

    @AfterEach
    void tearDown() {
        db.restore();
        jdbcTemplate.update("DELETE FROM audit_log WHERE admin_user_id = ?", admin.getId());
        jdbcTemplate.update("DELETE FROM admin_user WHERE id = ?", admin.getId());
    }

    // ------------------------------------------------------------------ quotes and validation

    @Test
    void quoteDefaultsToTheSubsidyAndShowsTheFullAmountDifference() throws Exception {
        // Adult bed 2 nights + child mat 1 night.
        JsonNode q = quote(family(""));
        assertThat(q.path("subsidyOptOut").asBoolean()).isFalse();
        assertThat(q.path("registrationTotal").asLong()).isEqualTo(30000);
        assertThat(q.path("accommodationGross").asLong()).isEqualTo(70000);
        assertThat(q.path("accommodationSubsidy").asLong()).isEqualTo(40000);
        assertThat(q.path("subsidyWaived").asLong()).isZero();
        assertThat(q.path("subsidyAvailable").asLong()).isEqualTo(40000);
        assertThat(q.path("accommodationNet").asLong()).isEqualTo(30000);
        assertThat(q.path("giftAmount").asLong()).isZero();
        assertThat(q.path("feesTotal").asLong()).isEqualTo(60000);
        assertThat(q.path("payableTotal").asLong()).isEqualTo(60000);

        JsonNode full = quote(family(",\"subsidyOptOut\":true,\"giftPaise\":25050"));
        assertThat(full.path("subsidyOptOut").asBoolean()).isTrue();
        assertThat(full.path("accommodationSubsidy").asLong()).isZero();
        assertThat(full.path("subsidyWaived").asLong()).isEqualTo(40000);
        assertThat(full.path("subsidyAvailable").asLong()).isEqualTo(40000);
        assertThat(full.path("accommodationNet").asLong()).isEqualTo(70000);
        assertThat(full.path("giftAmount").asLong()).isEqualTo(25050);
        assertThat(full.path("feesTotal").asLong()).isEqualTo(100000);
        assertThat(full.path("payableTotal").asLong()).isEqualTo(125050);
        JsonNode bedLine = full.path("participants").get(0).path("lines").get(1);
        assertThat(bedLine.path("subsidy").asLong()).isZero();
        assertThat(bedLine.path("subsidyWaived").asLong()).isEqualTo(15000);
        assertThat(bedLine.path("net").asLong()).isEqualTo(30000);
    }

    @Test
    void withoutAccommodationTheChoiceIsIgnoredAndOnlyTheGiftIsAdded() throws Exception {
        String body = booking("9876511111", ",\"subsidyOptOut\":true,\"giftPaise\":10000",
                participant("Day Visitor", 30, "MALE", null, null, null));
        JsonNode q = quote(body);
        assertThat(q.path("subsidyOptOut").asBoolean()).isFalse();
        assertThat(q.path("subsidyWaived").asLong()).isZero();
        assertThat(q.path("subsidyAvailable").asLong()).isZero();
        assertThat(q.path("payableTotal").asLong()).isEqualTo(30000); // 200 registration + 100 gift
        JsonNode created = createOk(body);
        assertThat(created.path("amount").asLong()).isEqualTo(30000);
        assertThat(db.count("SELECT subsidy_opt_out FROM booking")).isZero();
    }

    @Test
    void invalidGiftAmountsAreRejectedByTheServer() throws Exception {
        for (String gift : new String[] { "-1", "25.5", "\"abc\"", "1000000001", "1e3" }) {
            quoteCall(family(",\"giftPaise\":" + gift)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.error.fieldErrors.giftPaise").exists());
        }
        quoteCall(family(",\"giftPaise\":1000000000")).andExpect(status().isOk());
        quoteCall(family(",\"giftPaise\":null")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.giftAmount").value(0));
        createCall(family(",\"giftPaise\":-100"), UUID.randomUUID().toString()).andExpect(status().isBadRequest());
        assertThat(db.count("SELECT COUNT(*) FROM booking")).isZero();
    }

    // ------------------------------------------------------------------ checkout, payment, webhook

    @Test
    void checkoutPersistsTheChoiceAndGiftAndChargesExactlyTheBackendTotal() throws Exception {
        JsonNode data = createOk(family(",\"subsidyOptOut\":true,\"giftPaise\":25050"));
        String ref = data.path("bookingReference").asString();
        String orderId = data.path("razorpay").path("orderId").asString();
        assertThat(data.path("amount").asLong()).isEqualTo(125050);
        verify(gateway).createOrder(eq(125050L), eq("INR"), eq(ref + "-1"), any());

        assertThat(db.count("SELECT COUNT(*) FROM booking WHERE subsidy_opt_out = 1 AND accommodation_gross_paise = 70000 "
                + "AND accommodation_subsidy_paise = 0 AND accommodation_subsidy_waived_paise = 40000 AND gift_paise = 25050 "
                + "AND payable_total_paise = 125050")).isEqualTo(1);
        assertThat(db.count("SELECT COUNT(*) FROM booking_price_snapshot WHERE revision_no = 1 AND subsidy_opt_out = 1 "
                + "AND accommodation_subsidy_waived_paise = 40000 AND gift_paise = 25050 AND payable_total_paise = 125050")).isEqualTo(1);
        assertThat(db.count("SELECT SUM(accommodation_subsidy_waived_paise) FROM participant_charge")).isEqualTo(40000);
        assertThat(db.count("SELECT SUM(participant_payable_paise) FROM participant_charge")).isEqualTo(100000); // gift is booking-level
        assertThat(db.count("SELECT SUM(subsidy_waived_paise) FROM charge_line WHERE line_type = 'ACCOMMODATION'")).isEqualTo(40000);
        assertThat(db.count("SELECT SUM(subsidy_paise) FROM charge_line")).isZero();
        assertThat(db.count("SELECT amount_paise FROM payment_order")).isEqualTo(125050);

        // A capture for the old (subsidised) amount does not confirm; the exact backend total does.
        String captured = webhook("payment.captured", "pay_G1", orderId, 125050);
        postWebhook(captured, hmac(WEBHOOK_SECRET, captured), "evt_g1").andExpect(status().isOk());
        postWebhook(captured, hmac(WEBHOOK_SECRET, captured), "evt_g1").andExpect(status().isOk()); // redelivery
        postWebhook(captured, hmac(WEBHOOK_SECRET, captured), "evt_g2").andExpect(status().isOk()); // same payment, new event id
        assertThat(db.string("SELECT booking_status FROM booking")).isEqualTo("CONFIRMED");
        assertThat(db.count("SELECT COUNT(*) FROM payment_transaction WHERE status = 'CAPTURED'")).isEqualTo(1);
        assertThat(db.count("SELECT gift_paise FROM booking")).isEqualTo(25050);

        // Emails: breakdown and both thank-you notes, from persisted data.
        long id = bookingId(ref);
        EmailRenderer.Message conf = render(EmailOutbox.Template.BOOKING_CONFIRMATION, id);
        assertThat(conf.text()).contains(OPT_OUT_THANKS).contains(GIFT_THANKS + " \u20B9250.50")
                .contains("Gift offering").contains("MGH subsidy waived").contains("\u20B91,250.50");
        assertThat(conf.html()).contains("Gift offering");
        EmailRenderer.Message receipt = render(EmailOutbox.Template.PAYMENT_RECEIPT, id);
        assertThat(receipt.text()).contains(OPT_OUT_THANKS).contains(GIFT_THANKS).contains("\u20B91,250.50");
        assertThat(db.count("SELECT COUNT(*) FROM email_outbox WHERE booking_id = ? AND template_code = 'BOOKING_CONFIRMATION'", id))
                .isEqualTo(1);

        // Admin detail, dashboard, report.
        JsonNode t = getData(BOOKINGS + ref).path("totals");
        assertThat(t.path("subsidyOptOut").asBoolean()).isTrue();
        assertThat(t.path("subsidyWaived").asLong()).isEqualTo(40000);
        assertThat(t.path("accommodationNet").asLong()).isEqualTo(70000);
        assertThat(t.path("gift").asLong()).isEqualTo(25050);
        assertThat(t.path("feesTotal").asLong()).isEqualTo(100000);
        assertThat(t.path("payable").asLong()).isEqualTo(125050);
        JsonNode money = getData("/api/v1/admin/dashboard/summary").path("money");
        assertThat(money.path("fullPaymentBookings").asLong()).isEqualTo(1);
        assertThat(money.path("subsidyWaived").asLong()).isEqualTo(40000);
        assertThat(money.path("giftOfferings").asLong()).isEqualTo(25050);
        JsonNode report = getData("/api/v1/admin/reports/subsidies");
        assertThat(stat(report, "Gift offerings")).isEqualTo(25050);
        assertThat(stat(report, "Subsidy waived")).isEqualTo(40000);
    }

    @Test
    void defaultBookingEmailsHaveNoThankYouNotesAndUnpaidGiftsAreNotCounted() throws Exception {
        String ref = paidBooking(family(""));
        long id = bookingId(ref);
        EmailRenderer.Message conf = render(EmailOutbox.Template.BOOKING_CONFIRMATION, id);
        assertThat(conf.text()).doesNotContain(OPT_OUT_THANKS).doesNotContain(GIFT_THANKS).doesNotContain("Gift offering")
                .contains("MGH subsidy");

        createOk(booking("9876522222", ",\"giftPaise\":50000", participant("Unpaid", 30, "MALE", null, null, null)));
        JsonNode money = getData("/api/v1/admin/dashboard/summary").path("money");
        assertThat(money.path("giftOfferings").asLong()).isZero(); // unpaid booking (A8)
        assertThat(money.path("fullPaymentBookings").asLong()).isZero();
    }

    @Test
    void idempotencyKeyCoversTheChoiceAndGift() throws Exception {
        String key = UUID.randomUUID().toString();
        createCall(family(",\"giftPaise\":1000"), key).andExpect(status().isOk());
        createCall(family(",\"giftPaise\":1000"), key).andExpect(status().isOk()); // replay
        createCall(family(",\"giftPaise\":2000"), key).andExpect(status().is4xxClientError());
        assertThat(db.count("SELECT COUNT(*) FROM booking")).isEqualTo(1);
        assertThat(db.count("SELECT COUNT(*) FROM payment_order")).isEqualTo(1);
    }

    // ------------------------------------------------------------------ admin changes

    @Test
    void adminEditChangesTheChoiceAndGiftWithANewRevisionAndRecordedDifference() throws Exception {
        String ref = paidBooking(family(",\"subsidyOptOut\":true,\"giftPaise\":25050"));
        long adult = participantId("Adult Bed");
        long child = participantId("Child Mat");
        String people = participantEdit(adult, "Adult Bed", 30, "MALE", "BED", null, BOTH_NIGHTS) + ","
                + participantEdit(child, "Child Mat", 8, "MALE", "MAT", "FEMALE", "[\"2027-01-15\"]");
        String body = "{\"version\":" + version(ref) + ",\"reason\":\"Family changed their mind\",\"subsidyOptOut\":false,"
                + "\"giftPaise\":5000,\"participants\":[" + people + "]}";

        JsonNode preview = data(send(post(BOOKINGS + ref + "/changes/preview"), body).andExpect(status().isOk()));
        assertThat(preview.path("previousPayable").asLong()).isEqualTo(125050);
        assertThat(preview.path("revisedPayable").asLong()).isEqualTo(65000); // 600 fees + 50 gift
        assertThat(preview.path("changes").toString()).contains("Subsidy choice").contains("Gift offering");

        send(post(BOOKINGS + ref + "/changes/preview"), body.replace("\"giftPaise\":5000", "\"giftPaise\":-5"))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.fieldErrors.giftPaise").exists());

        JsonNode result = data(send(patch(BOOKINGS + ref), body).andExpect(status().isOk()));
        assertThat(result.path("difference").asLong()).isEqualTo(65000 - 125050);
        assertThat(result.path("settlement").asString()).isEqualTo("PENDING_REFUND");
        assertThat(db.count("SELECT COUNT(*) FROM booking WHERE subsidy_opt_out = 0 AND accommodation_subsidy_waived_paise = 0 "
                + "AND accommodation_subsidy_paise = 40000 AND gift_paise = 5000 AND current_price_revision = 2")).isEqualTo(1);
        // Revision 1 stays exactly as charged.
        assertThat(db.count("SELECT COUNT(*) FROM booking_price_snapshot WHERE revision_no = 1 AND subsidy_opt_out = 1 "
                + "AND gift_paise = 25050 AND payable_total_paise = 125050")).isEqualTo(1);
        assertThat(db.count("SELECT COUNT(*) FROM booking_price_snapshot WHERE revision_no = 2 AND subsidy_opt_out = 0 "
                + "AND gift_paise = 5000 AND payable_total_paise = 65000")).isEqualTo(1);
        assertThat(db.count("SELECT COUNT(*) FROM audit_log a JOIN booking b ON b.id = a.booking_id "
                + "WHERE b.public_reference = ? AND a.action = 'BOOKING_EDITED'", ref)).isEqualTo(1);

        // Omitting both fields keeps them.
        String keep = "{\"version\":" + version(ref) + ",\"reason\":\"Name fix\",\"participants\":["
                + people.replace("\"Adult Bed\"", "\"Adult Bedford\"") + "]}";
        send(patch(BOOKINGS + ref), keep).andExpect(status().isOk());
        assertThat(db.count("SELECT gift_paise FROM booking")).isEqualTo(5000);
        assertThat(db.count("SELECT payable_total_paise FROM booking")).isEqualTo(65000);
    }

    @Test
    void cancellationNeverRefundsTheGift() throws Exception {
        String ref = paidBooking(family(",\"subsidyOptOut\":true,\"giftPaise\":25050"));
        long child = participantId("Child Mat");

        // Partial: the child's mat (100 gross, all waived) and registration (100) leave; the opt-out and gift stay.
        String cancelChild = "{\"version\":" + version(ref) + ",\"reason\":\"Child unwell\",\"participantIds\":[" + child + "]}";
        JsonNode part = data(send(post(BOOKINGS + ref + "/cancel"), cancelChild).andExpect(status().isOk()));
        assertThat(part.path("difference").asLong()).isEqualTo(-20000);
        assertThat(db.count("SELECT COUNT(*) FROM booking WHERE subsidy_opt_out = 1 AND accommodation_subsidy_waived_paise = 30000 "
                + "AND gift_paise = 25050 AND payable_total_paise = 105050")).isEqualTo(1);

        // Whole: everything except the gift is due back.
        String cancelAll = "{\"version\":" + version(ref) + ",\"reason\":\"Family withdrew\",\"participantIds\":[]}";
        JsonNode all = data(send(post(BOOKINGS + ref + "/cancel"), cancelAll).andExpect(status().isOk()));
        assertThat(all.path("difference").asLong()).isEqualTo(25050 - 105050);
        assertThat(db.count("SELECT COUNT(*) FROM booking WHERE booking_status = 'CANCELLED' AND subsidy_opt_out = 0 "
                + "AND accommodation_gross_paise = 0 AND gift_paise = 25050 AND payable_total_paise = 25050")).isEqualTo(1);
        // Balance: 1,000.00 to refund in total (200 + 800), the gift is kept.
        assertThat(getData(BOOKINGS + ref).path("financials").path("balance").asLong()).isEqualTo(-100000);
        JsonNode money = getData("/api/v1/admin/dashboard/summary").path("money");
        assertThat(money.path("giftOfferings").asLong()).isEqualTo(25050); // cancelled but paid: the gift counts
    }

    @Test
    void giftReportKeepsBookingGiftsAndStandaloneOfferingsApart() throws Exception {
        String ref = paidBooking(booking("9876522222", ",\"giftPaise\":10000",
                participant("Day Giver", 40, "FEMALE", null, null, null)));
        // A verified standalone offering (V14) and a pending one; neither touches the booking.
        jdbcTemplate.update("""
                INSERT INTO gift_offering (receipt_number, access_token, amount_paise, status, provider_order_id,
                       provider_payment_id, paid_at, idempotency_key, request_hash)
                VALUES ('GIFT27-AAAAAA', REPEAT('a', 43), 50000, 'PAID', 'order_SA', 'pay_SA', UTC_TIMESTAMP(3), 'k-standalone-1',
                        REPEAT('0', 64)),
                       ('GIFT27-BBBBBB', REPEAT('b', 43), 7000, 'PENDING', 'order_SB', NULL, NULL, 'k-standalone-2', REPEAT('0', 64))""");
        JsonNode report = getData("/api/v1/admin/reports/gifts");
        assertThat(stat(report, "Collected")).isEqualTo(50000);
        assertThat(stat(report, "Pending offerings")).isEqualTo(1);
        assertThat(stat(report, "Booking gift offerings")).isEqualTo(10000);
        assertThat(stat(report, "All gift offerings, net")).isEqualTo(60000);
        JsonNode bookingRows = report.path("sections").get(3).path("rows");
        assertThat(bookingRows.size()).isEqualTo(1);
        assertThat(bookingRows.get(0).get(0).asString()).isEqualTo(ref);
        JsonNode money = getData("/api/v1/admin/dashboard/summary").path("money");
        assertThat(money.path("giftOfferings").asLong()).isEqualTo(10000);
        assertThat(money.path("standaloneGiftNet").asLong()).isEqualTo(50000);
        assertThat(money.path("netCollections").asLong()).isEqualTo(30000); // booking payment only (200 + 100 gift)
    }

    // ------------------------------------------------------------------ helpers

    static String participant(String name, int age, String gender, String type, String dorm, String nights) {
        return "{\"fullName\":\"" + name + "\",\"age\":" + age + ",\"gender\":\"" + gender + "\",\"churchName\":\"MGH\","
                + "\"place\":\"Madurai\",\"attendanceDates\":" + ALL_DATES
                + (type == null ? "" : ",\"accommodationType\":\"" + type + "\",\"accommodationNights\":" + nights)
                + (dorm == null ? "" : ",\"matDormitory\":\"" + dorm + "\"") + "}";
    }

    static String participantEdit(Long id, String name, int age, String gender, String type, String dorm, String nights) {
        return "{\"participantId\":" + id + "," + participant(name, age, gender, type, dorm, nights).substring(1);
    }

    static String booking(String mobile, String extra, String... participants) {
        return "{\"primaryMobile\":\"" + mobile + "\",\"confirmMobile\":\"" + mobile + "\",\"email\":\"family@example.com\","
                + "\"preferredLanguage\":\"en\",\"termsAccepted\":true" + extra + ",\"participants\":["
                + String.join(",", participants) + "]}";
    }

    /** Adult BED 2 nights + child MAT 1 night: 600.00 subsidised, 1,000.00 at the full amount. */
    static String family(String extra) {
        return booking("9876543210", extra, participant("Adult Bed", 30, "MALE", "BED", null, BOTH_NIGHTS),
                participant("Child Mat", 8, "MALE", "MAT", "FEMALE", "[\"2027-01-15\"]"));
    }

    ResultActions quoteCall(String body) throws Exception {
        return mvc.perform(post("/api/v1/public/booking-quotes").contentType(MediaType.APPLICATION_JSON).content(body));
    }

    JsonNode quote(String body) throws Exception {
        return data(quoteCall(body).andExpect(status().isOk()));
    }

    ResultActions createCall(String body, String key) throws Exception {
        return mvc.perform(post("/api/v1/public/bookings").contentType(MediaType.APPLICATION_JSON).content(body)
                .header("Idempotency-Key", key));
    }

    JsonNode createOk(String body) throws Exception {
        return data(createCall(body, UUID.randomUUID().toString()).andExpect(status().isOk()));
    }

    String paidBooking(String body) throws Exception {
        JsonNode d = createOk(body);
        String ref = d.path("bookingReference").asString();
        String orderId = d.path("razorpay").path("orderId").asString();
        String paymentId = "pay_" + ref.substring(5);
        when(gateway.fetchPayment(paymentId)).thenReturn(
                new ProviderPayment(paymentId, orderId, "captured", d.path("amount").asLong(), "INR", "upi", null, null));
        mvc.perform(post("/api/v1/public/payments/razorpay/verify").contentType(MediaType.APPLICATION_JSON)
                .content("{\"bookingReference\":\"" + ref + "\",\"razorpayOrderId\":\"" + orderId + "\",\"razorpayPaymentId\":\""
                        + paymentId + "\",\"razorpaySignature\":\"" + hmac(KEY_SECRET, orderId + "|" + paymentId) + "\"}"))
                .andExpect(jsonPath("$.data.result").value("CONFIRMED"));
        return ref;
    }

    String webhook(String event, String paymentId, String orderId, long amount) {
        return "{\"entity\":\"event\",\"event\":\"" + event + "\",\"payload\":{\"payment\":{\"entity\":{\"id\":\"" + paymentId
                + "\",\"order_id\":\"" + orderId + "\",\"status\":\"captured\",\"amount\":" + amount
                + ",\"currency\":\"INR\",\"method\":\"upi\"}}}}";
    }

    ResultActions postWebhook(String body, String signature, String eventId) throws Exception {
        return mvc.perform(post("/api/v1/webhooks/razorpay").contentType(MediaType.APPLICATION_JSON).content(body)
                .header("X-Razorpay-Signature", signature).header("X-Razorpay-Event-Id", eventId));
    }

    static String hmac(String secret, String data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
    }

    EmailRenderer.Message render(EmailOutbox.Template template, long bookingId) {
        String key = db.string("SELECT dedupe_key FROM email_outbox WHERE booking_id = ? AND template_code = ? ORDER BY id LIMIT 1",
                bookingId, template.name());
        return renderer.render(template, bookingId, key).orElseThrow();
    }

    ResultActions send(MockHttpServletRequestBuilder req, String body) throws Exception {
        return mvc.perform(req.with(as(admin)).with(xsrf()).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    JsonNode data(ResultActions r) throws Exception {
        return json.readTree(r.andReturn().getResponse().getContentAsString()).path("data");
    }

    JsonNode getData(String url) throws Exception {
        return data(mvc.perform(get(url).with(as(admin))).andExpect(status().isOk()));
    }

    static long stat(JsonNode report, String label) {
        for (JsonNode s : report.path("stats")) {
            if (s.path("label").asString().equals(label)) {
                return s.path("value").asLong();
            }
        }
        throw new AssertionError("stat not found: " + label);
    }

    int version(String ref) {
        return db.count("SELECT version FROM booking WHERE public_reference = ?", ref);
    }

    long bookingId(String ref) {
        return jdbcTemplate.queryForObject("SELECT id FROM booking WHERE public_reference = ?", Long.class, ref);
    }

    long participantId(String name) {
        return jdbcTemplate.queryForObject("SELECT id FROM participant WHERE full_name = ?", Long.class, name);
    }
}
