package com.family.camp.booking;

import static com.family.camp.support.AdminTestSupport.as;
import static com.family.camp.support.AdminTestSupport.xsrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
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
import com.family.camp.payment.RazorpayGateway;
import com.family.camp.payment.RazorpayGateway.ProviderPayment;
import com.family.camp.support.AdminTestSupport;
import com.family.camp.support.BookingDbSupport;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** D6 duplicate warnings: matching rule, paid-only, notification, booking detail, report and audited dismissal. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIf("com.family.camp.FamilyCampBackendApplicationTests#databaseConfigured")
class DuplicateFlowTest {

    static final String KEY_SECRET = "test-key-secret";
    static final String ALL_DATES = "[\"2027-01-15\",\"2027-01-16\",\"2027-01-17\"]";
    static final String BOOKINGS = "/api/v1/admin/bookings/";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired RateLimiter rateLimiter;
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
        admin = admins.createAdmin("dup-" + UUID.randomUUID().toString().substring(0, 8));
        when(gateway.createOrder(anyLong(), anyString(), anyString(), any()))
                .thenAnswer(inv -> "order_D" + orderSeq.incrementAndGet());
    }

    @AfterEach
    void tearDown() {
        db.restore();
        jdbcTemplate.update("DELETE FROM audit_log WHERE admin_user_id = ?", admin.getId());
        jdbcTemplate.update("DELETE FROM admin_user WHERE id = ?", admin.getId());
    }

    @Test
    void normalisesNamesAcrossCaseSpacingPunctuationAndScript() {
        assertThat(DuplicateService.normalize("  Ravi  Kumar. ")).isEqualTo(DuplicateService.normalize("ravi kumar"));
        assertThat(DuplicateService.normalize("R. Ravi-Kumar")).isEqualTo("rravikumar");
        // Tamil vowel signs are kept, so different names stay different.
        assertThat(DuplicateService.normalize("ரவி")).isNotEqualTo(DuplicateService.normalize("ரவ"));
        assertThat(DuplicateService.normalize("ரவி குமார்")).isEqualTo(DuplicateService.normalize("ரவிகுமார்"));
    }

    @Test
    void warnsOnSameNameAndCloseAgeInOtherPaidBookingsAndCanBeDismissed() throws Exception {
        String a = paidBooking("9876511111", participant("Ravi Kumar", 40), participant("Anu", 35));
        assertThat(notifications()).isZero(); // nothing to compare with yet
        createBooking("9876522222", participant("Ravi Kumar", 40)); // unpaid: never compared (A8)
        String d = paidBooking("9876544444", participant("Ravi Kumar", 45)); // age too far apart
        assertThat(notifications()).isZero();
        String b = paidBooking("9876533333", participant("ravi  kumar.", 41), participant("Anu", 50));

        assertThat(notifications()).isEqualTo(1);
        assertThat(db.string("SELECT message FROM admin_notification WHERE notification_type = 'DUPLICATE_PARTICIPANT_SUSPECTED'"))
                .contains(b).contains(a).doesNotContain("Ravi");

        JsonNode warnings = getData(BOOKINGS + a).path("duplicates");
        assertThat(warnings.size()).isEqualTo(1);
        assertThat(warnings.get(0).path("participantName").asString()).isEqualTo("Ravi Kumar");
        assertThat(warnings.get(0).path("otherReference").asString()).isEqualTo(b);
        assertThat(warnings.get(0).path("otherAge").asInt()).isEqualTo(41);
        assertThat(getData(BOOKINGS + d).path("duplicates").size()).isZero();

        JsonNode report = getData("/api/v1/admin/reports/duplicates");
        JsonNode rows = report.path("sections").get(0).path("rows");
        assertThat(rows.size()).isEqualTo(2);
        assertThat(rows.toString()).contains(a).contains(b).doesNotContain(d);

        long raviA = participantId(a, "Ravi Kumar");
        long raviB = participantId(b, "ravi  kumar.");
        long anuA = participantId(a, "Anu");
        long anuB = participantId(b, "Anu");
        send(post(BOOKINGS + "duplicates/dismiss"), dismiss(raviA, raviB, " ")).andExpect(status().isBadRequest());
        send(post(BOOKINGS + "duplicates/dismiss"), dismiss(anuA, anuB, "Different")).andExpect(status().isConflict());
        send(post(BOOKINGS + "duplicates/dismiss"), dismiss(raviB, raviA, "Father and son")).andExpect(status().isOk());
        send(post(BOOKINGS + "duplicates/dismiss"), dismiss(raviA, raviB, "Again")).andExpect(status().isConflict());

        assertThat(getData(BOOKINGS + a).path("duplicates").size()).isZero();
        assertThat(getData("/api/v1/admin/reports/duplicates").path("sections").get(0).path("rows").size()).isZero();
        assertThat(db.count("SELECT COUNT(*) FROM audit_log WHERE action = 'DUPLICATE_DISMISSED' AND booking_id IN (?, ?)",
                bookingId(a), bookingId(b))).isEqualTo(2);

        // An admin edit that makes another pair match raises a new warning.
        String edit = "{\"version\":" + db.count("SELECT version FROM booking WHERE public_reference = ?", b)
                + ",\"reason\":\"Age typo\",\"participants\":[" + edited(raviB, "ravi  kumar.", 41) + "," + edited(anuB, "Anu", 36) + "]}";
        send(patch(BOOKINGS + b), edit).andExpect(status().isOk());
        assertThat(notifications()).isEqualTo(2);
        assertThat(getData(BOOKINGS + b).path("duplicates").get(0).path("otherReference").asString()).isEqualTo(a);

        // Cancelling a booking removes its participants from matching.
        send(post(BOOKINGS + b + "/cancel"), "{\"version\":" + db.count("SELECT version FROM booking WHERE public_reference = ?", b)
                + ",\"reason\":\"Withdrew\",\"participantIds\":[]}").andExpect(status().isOk());
        assertThat(getData(BOOKINGS + a).path("duplicates").size()).isZero();
    }

    // ------------------------------------------------------------------ helpers

    int notifications() {
        return db.count("SELECT COUNT(*) FROM admin_notification WHERE notification_type = 'DUPLICATE_PARTICIPANT_SUSPECTED'");
    }

    static String dismiss(long p, long other, String reason) {
        return "{\"participantId\":" + p + ",\"otherParticipantId\":" + other + ",\"reason\":\"" + reason + "\"}";
    }

    static String participant(String name, int age) {
        return "{\"fullName\":\"" + name + "\",\"age\":" + age + ",\"gender\":\"MALE\",\"churchName\":\"MGH\","
                + "\"place\":\"Madurai\",\"attendanceDates\":" + ALL_DATES + "}";
    }

    static String edited(long id, String name, int age) {
        return "{\"participantId\":" + id + "," + participant(name, age).substring(1);
    }

    ResultActions send(MockHttpServletRequestBuilder req, String body) throws Exception {
        return mvc.perform(req.with(as(admin)).with(xsrf()).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    JsonNode getData(String url) throws Exception {
        return json.readTree(mvc.perform(get(url).with(as(admin))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("data");
    }

    String[] createBooking(String mobile, String... participants) throws Exception {
        String body = "{\"primaryMobile\":\"" + mobile + "\",\"confirmMobile\":\"" + mobile + "\",\"email\":\"f@example.com\","
                + "\"preferredLanguage\":\"en\",\"termsAccepted\":true,\"participants\":[" + String.join(",", participants) + "]}";
        JsonNode d = json.readTree(mvc.perform(post("/api/v1/public/bookings").contentType(MediaType.APPLICATION_JSON)
                .content(body).header("Idempotency-Key", UUID.randomUUID().toString())).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("data");
        return new String[] { d.path("bookingReference").asString(), d.path("razorpay").path("orderId").asString() };
    }

    String paidBooking(String mobile, String... participants) throws Exception {
        String[] created = createBooking(mobile, participants);
        String ref = created[0];
        String orderId = created[1];
        String paymentId = "pay_" + ref.substring(5);
        long amount = jdbcTemplate.queryForObject("SELECT payable_total_paise FROM booking WHERE public_reference = ?", Long.class, ref);
        when(gateway.fetchPayment(paymentId)).thenReturn(new ProviderPayment(paymentId, orderId, "captured", amount, "INR", "upi", null, null));
        mvc.perform(post("/api/v1/public/payments/razorpay/verify").contentType(MediaType.APPLICATION_JSON)
                .content("{\"bookingReference\":\"" + ref + "\",\"razorpayOrderId\":\"" + orderId + "\",\"razorpayPaymentId\":\""
                        + paymentId + "\",\"razorpaySignature\":\"" + hmac(orderId + "|" + paymentId) + "\"}"))
                .andExpect(jsonPath("$.data.result").value("CONFIRMED"));
        return ref;
    }

    static String hmac(String data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(KEY_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
    }

    long bookingId(String ref) {
        return jdbcTemplate.queryForObject("SELECT id FROM booking WHERE public_reference = ?", Long.class, ref);
    }

    long participantId(String ref, String name) {
        return jdbcTemplate.queryForObject("SELECT p.id FROM participant p JOIN booking b ON b.id = p.booking_id "
                + "WHERE b.public_reference = ? AND p.full_name = ?", Long.class, ref, name);
    }
}
