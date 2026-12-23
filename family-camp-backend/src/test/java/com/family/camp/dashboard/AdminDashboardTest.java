package com.family.camp.dashboard;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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
import org.springframework.test.web.servlet.request.RequestPostProcessor;

import com.family.camp.common.ratelimit.RateLimiter;
import com.family.camp.payment.RazorpayGateway;
import com.family.camp.payment.RazorpayGateway.ProviderPayment;
import com.family.camp.support.BookingDbSupport;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Dashboard aggregates over committed bookings (A8: unpaid checkouts never count as registrations). */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIf("com.family.camp.FamilyCampBackendApplicationTests#databaseConfigured")
class AdminDashboardTest {

    static final String ALL_DATES = "[\"2027-01-15\",\"2027-01-16\",\"2027-01-17\"]";
    static final String SUMMARY = "/api/v1/admin/dashboard/summary";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired RateLimiter rateLimiter;
    @Autowired ObjectMapper json;
    @MockitoBean RazorpayGateway gateway;

    BookingDbSupport db;
    final AtomicInteger orderSeq = new AtomicInteger();

    @BeforeEach
    void setUp() {
        rateLimiter.clear();
        db = new BookingDbSupport(jdbcTemplate);
        db.openRegistration();
        db.setPoolTotals(5);
        when(gateway.createOrder(anyLong(), anyString(), anyString(), any()))
                .thenAnswer(inv -> "order_D" + orderSeq.incrementAndGet());
    }

    @AfterEach
    void tearDown() {
        db.restore();
        if (dashAdmin != null) {
            jdbcTemplate.update("DELETE FROM audit_log WHERE admin_user_id = ?", dashAdmin.getId());
            jdbcTemplate.update("DELETE FROM admin_user WHERE id = ?", dashAdmin.getId());
        }
    }

    @Autowired com.family.camp.support.AdminTestSupport admins;
    com.family.camp.admin.AdminUser dashAdmin;

    /** The session filter checks every admin request against a persisted, active account. */
    RequestPostProcessor admin() {
        if (dashAdmin == null) {
            dashAdmin = admins.createAdmin("dash_" + System.nanoTime() % 1_000_000_000L);
        }
        return com.family.camp.support.AdminTestSupport.as(dashAdmin);
    }

    /** Adult BED both nights + child MAT (women's dorm) on the 15th; payable 60000 paise. */
    static String familyBooking() {
        String adult = "{\"fullName\":\"Adult Bed\",\"age\":30,\"gender\":\"MALE\",\"churchName\":\"MGH\",\"place\":\"Madurai\","
                + "\"attendanceDates\":" + ALL_DATES + ",\"accommodationType\":\"BED\",\"accommodationNights\":[\"2027-01-15\",\"2027-01-16\"]}";
        String child = "{\"fullName\":\"Child Mat\",\"age\":8,\"gender\":\"MALE\",\"churchName\":\"MGH\",\"place\":\"Madurai\","
                + "\"attendanceDates\":" + ALL_DATES + ",\"accommodationType\":\"MAT\",\"matDormitory\":\"FEMALE\","
                + "\"accommodationNights\":[\"2027-01-15\"]}";
        return "{\"primaryMobile\":\"98765 43210\",\"confirmMobile\":\"+919876543210\",\"preferredLanguage\":\"en\","
                + "\"termsAccepted\":true,\"participants\":[" + adult + "," + child + "]}";
    }

    JsonNode createBooking() throws Exception {
        String res = mvc.perform(post("/api/v1/public/bookings").contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", UUID.randomUUID().toString()).content(familyBooking()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(res).path("data");
    }

    void pay(JsonNode booking, String paymentId, long amount) throws Exception {
        String ref = booking.path("bookingReference").asString();
        String orderId = booking.path("razorpay").path("orderId").asString();
        when(gateway.fetchPayment(paymentId))
                .thenReturn(new ProviderPayment(paymentId, orderId, "captured", amount, "INR", "upi", null, null));
        String body = "{\"bookingReference\":\"" + ref + "\",\"razorpayOrderId\":\"" + orderId + "\",\"razorpayPaymentId\":\""
                + paymentId + "\",\"razorpaySignature\":\"" + hmac(orderId + "|" + paymentId) + "\"}";
        mvc.perform(post("/api/v1/public/payments/razorpay/verify").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
    }

    JsonNode summary() throws Exception {
        String res = mvc.perform(get(SUMMARY).with(admin())).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(res).path("data");
    }

    static JsonNode pool(JsonNode summary, String night, String type, String pool) {
        for (JsonNode p : summary.path("accommodation")) {
            if (p.path("night").asString().equals(night) && p.path("type").asString().equals(type)
                    && p.path("pool").asString().equals(pool)) {
                return p;
            }
        }
        throw new AssertionError("no pool " + night + " " + type + " " + pool);
    }

    static String hmac(String data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec("test-key-secret".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
    }

    // ------------------------------------------------------------------ tests

    @Test
    void requiresAdminSession() throws Exception {
        mvc.perform(get(SUMMARY)).andExpect(status().isUnauthorized());
    }

    @Test
    void emptyCampShowsZeroTotalsAndEveryPool() throws Exception {
        JsonNode s = summary();
        assertThat(s.path("generatedAt").asString()).endsWith("+05:30");
        assertThat(s.path("registrations").path("registrations").asLong()).isZero();
        assertThat(s.path("registrations").path("participants").asLong()).isZero();
        assertThat(s.path("attendance")).hasSize(3);
        assertThat(s.path("attendance").get(0).path("date").asString()).isEqualTo("2027-01-15");
        assertThat(s.path("accommodation")).hasSize(6); // 2 nights × (BED/FAMILY, MAT/MALE, MAT/FEMALE)
        assertThat(pool(s, "2027-01-15", "BED", "FAMILY").path("available").asInt()).isEqualTo(5);
        assertThat(s.path("money").path("netCollections").asLong()).isZero();
        // setUp gives pools a total with no rooms behind it, which the reconciliation view rightly flags
        assertThat(s.path("exceptions").path("inventoryDiscrepancies").asLong())
                .isEqualTo(db.count("SELECT COUNT(*) FROM v_inventory_reconciliation WHERE NOT is_consistent"));
        assertThat(s.path("recentNotifications")).isEmpty();
    }

    @Test
    void countsOnlyPaidRegistrationsAndReportsUnpaidSeparately() throws Exception {
        pay(createBooking(), "pay_D1", 60000);   // confirmed
        createBooking();                          // unpaid checkout, hold still active

        JsonNode s = summary();
        JsonNode r = s.path("registrations");
        assertThat(r.path("registrations").asLong()).isEqualTo(1);
        assertThat(r.path("confirmedBookings").asLong()).isEqualTo(1);
        assertThat(r.path("unpaidCheckouts").asLong()).isEqualTo(1);
        assertThat(r.path("participants").asLong()).isEqualTo(2);
        assertThat(r.path("adults").asLong()).isEqualTo(1);
        assertThat(r.path("children").asLong()).isEqualTo(1);
        for (JsonNode day : s.path("attendance")) {
            assertThat(day.path("confirmed").asLong()).isEqualTo(2);
        }

        JsonNode bed15 = pool(s, "2027-01-15", "BED", "FAMILY");
        assertThat(bed15.path("requestedConfirmed").asLong()).isEqualTo(1);
        assertThat(bed15.path("paidUnallocated").asInt()).isEqualTo(1);
        assertThat(bed15.path("held").asInt()).isEqualTo(1);   // the unpaid checkout's hold
        assertThat(bed15.path("available").asInt()).isEqualTo(3);
        // counters match holds and entitlements; only total vs room stock differs (no rooms in this test)
        assertThat(db.count("SELECT COUNT(*) FROM v_inventory_reconciliation WHERE held_quantity <> expected_held "
                + "OR paid_unallocated_quantity <> expected_paid_unallocated")).isZero();

        JsonNode m = s.path("money");
        assertThat(m.path("payable").asLong()).isEqualTo(60000);
        assertThat(m.path("accommodationGross").asLong() - m.path("accommodationSubsidy").asLong()
                + m.path("registrationFees").asLong()).isEqualTo(60000);
        assertThat(m.path("verifiedCollections").asLong()).isEqualTo(60000);
        assertThat(m.path("netCollections").asLong()).isEqualTo(60000);
        assertThat(s.path("payments").path("capturedCount").asLong()).isEqualTo(1);
        assertThat(s.path("exceptions").path("emailsQueued").asLong()).isZero(); // no email address on this booking
        assertThat(s.path("exceptions").path("staleUnpaidCheckouts").asLong()).isZero();

        db.jdbc().update("UPDATE booking SET created_at = UTC_TIMESTAMP(3) - INTERVAL 45 MINUTE "
                + "WHERE booking_status = 'PENDING_PAYMENT'");
        assertThat(summary().path("exceptions").path("staleUnpaidCheckouts").asLong()).isEqualTo(1);
    }

    @Test
    void amountMismatchAppearsAsReviewAndNotificationButNotRegistration() throws Exception {
        pay(createBooking(), "pay_DM", 100);

        JsonNode s = summary();
        assertThat(s.path("registrations").path("registrations").asLong()).isZero();
        assertThat(s.path("exceptions").path("openPaymentReviews").asLong()).isEqualTo(1);
        assertThat(s.path("exceptions").path("openNotifications").asLong()).isEqualTo(1);
        assertThat(s.path("money").path("verifiedCollections").asLong()).isEqualTo(100); // money received is still shown
        JsonNode n = s.path("recentNotifications").get(0);
        assertThat(n.path("type").asString()).isEqualTo("PAYMENT_AMOUNT_MISMATCH");
        assertThat(n.path("bookingReference").asString()).startsWith("FC27-");
        assertThat(n.path("createdAt").asString()).endsWith("+05:30");
    }
}
