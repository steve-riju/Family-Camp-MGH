package com.family.camp.participant;

import static com.family.camp.support.AdminTestSupport.as;
import static com.family.camp.support.AdminTestSupport.xsrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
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

import com.family.camp.admin.AdminUser;
import com.family.camp.common.ratelimit.RateLimiter;
import com.family.camp.payment.RazorpayGateway;
import com.family.camp.payment.RazorpayGateway.ProviderPayment;
import com.family.camp.support.AdminTestSupport;
import com.family.camp.support.BookingDbSupport;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** docs/06 §5 participant search over committed data: filters, scopes (A8/B2), duplicates flag, no contact data. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIf("com.family.camp.FamilyCampBackendApplicationTests#databaseConfigured")
class ParticipantSearchFlowTest {

    static final String KEY_SECRET = "test-key-secret";
    static final String URL = "/api/v1/admin/participants";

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
        db.setPoolTotals(10);
        admin = admins.createAdmin("ps-" + UUID.randomUUID().toString().substring(0, 8));
        when(gateway.createOrder(anyLong(), anyString(), anyString(), any()))
                .thenAnswer(inv -> "order_P" + orderSeq.incrementAndGet());
    }

    @AfterEach
    void tearDown() {
        db.restore();
        jdbcTemplate.update("DELETE FROM audit_log WHERE admin_user_id = ?", admin.getId());
        jdbcTemplate.update("DELETE FROM admin_user WHERE id = ?", admin.getId());
    }

    @Test
    void searchesRegisteredParticipantsByEveryFilter() throws Exception {
        String a = paidBooking("9876511111",
                participant("Ravi Kumar", 40, "MALE", "MGH", "Madurai", "[\"2027-01-15\",\"2027-01-16\"]", "MAT", "MALE", "[\"2027-01-15\",\"2027-01-16\"]"),
                participant("Kavi", 8, "FEMALE", "MGH", "Madurai", "[\"2027-01-15\"]", null, null, null));
        String b = paidBooking("9876522222",
                participant("ravi kumar", 41, "MALE", "MGH", "Madurai", "[\"2027-01-16\"]", null, null, null),
                participant("Selvi", 35, "FEMALE", "Grace Church", "Dindigul", "[\"2027-01-16\"]", null, null, null));
        createBooking("9876533333", participant("Unpaid Person", 30, "MALE", "MGH", "Madurai", "[\"2027-01-15\"]", null, null, null));

        JsonNode all = search("");
        assertThat(all.path("total").asLong()).isEqualTo(4);
        assertThat(names(all)).containsExactly("Kavi", "Ravi Kumar", "ravi kumar", "Selvi"); // name order
        assertThat(all.toString()).doesNotContain("98765").doesNotContain("example.com"); // no contact data

        assertThat(names(search("q=grace"))).containsExactly("Selvi");
        assertThat(names(search("q=dindi"))).containsExactly("Selvi");
        assertThat(names(search("q=" + a))).containsExactly("Kavi", "Ravi Kumar");
        assertThat(names(search("ageClass=CHILD"))).containsExactly("Kavi");
        assertThat(names(search("gender=FEMALE"))).containsExactly("Kavi", "Selvi");
        assertThat(names(search("day=2027-01-15"))).containsExactly("Kavi", "Ravi Kumar");
        assertThat(names(search("accommodation=MAT_MALE"))).containsExactly("Ravi Kumar");
        assertThat(names(search("accommodation=NONE"))).containsExactly("Kavi", "ravi kumar", "Selvi");
        assertThat(names(search("room=AWAITING"))).containsExactly("Ravi Kumar");
        assertThat(names(search("room=ALLOCATED"))).isEmpty();
        assertThat(names(search("sort=age,desc"))).first().isEqualTo("ravi kumar");

        JsonNode ravi = search("accommodation=MAT_MALE").path("items").get(0);
        assertThat(ravi.path("bookingReference").asString()).isEqualTo(a);
        assertThat(ravi.path("pool").asString()).isEqualTo("MALE");
        assertThat(ravi.path("nights").size()).isEqualTo(2);
        assertThat(ravi.path("nights").get(0).path("room").isNull()).isTrue();
        assertThat(ravi.path("attendanceDates").size()).isEqualTo(2);

        // D6: the two Ravis are flagged and can be listed on their own.
        JsonNode dups = search("duplicates=true");
        assertThat(names(dups)).containsExactly("Ravi Kumar", "ravi kumar");
        assertThat(dups.path("items").get(0).path("possibleDuplicate").asBoolean()).isTrue();

        // Scopes: unpaid checkouts and cancelled participants only when asked (A8, B2).
        assertThat(names(search("scope=UNPAID"))).containsExactly("Unpaid Person");
        long selvi = jdbcTemplate.queryForObject("SELECT id FROM participant WHERE full_name = 'Selvi'", Long.class);
        mvc.perform(post("/api/v1/admin/bookings/" + b + "/cancel").with(as(admin)).with(xsrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":" + db.count("SELECT version FROM booking WHERE public_reference = ?", b)
                        + ",\"reason\":\"Cannot come\",\"participantIds\":[" + selvi + "]}")).andExpect(status().isOk());
        assertThat(names(search(""))).containsExactly("Kavi", "Ravi Kumar", "ravi kumar");
        assertThat(names(search("scope=CANCELLED"))).containsExactly("Selvi");

        mvc.perform(get(URL + "?scope=ALL").with(as(admin))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fieldErrors.scope").exists());
        mvc.perform(get(URL + "?sort=mobile").with(as(admin))).andExpect(status().isBadRequest());
        mvc.perform(get(URL)).andExpect(status().isUnauthorized());
    }

    // ------------------------------------------------------------------ helpers

    JsonNode search(String query) throws Exception {
        return json.readTree(mvc.perform(get(URL + "?" + query).with(as(admin))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("data");
    }

    static List<String> names(JsonNode page) {
        List<String> out = new ArrayList<>();
        page.path("items").forEach(i -> out.add(i.path("fullName").asString()));
        return out;
    }

    static String participant(String name, int age, String gender, String church, String place, String days, String type,
            String dorm, String nights) {
        return "{\"fullName\":\"" + name + "\",\"age\":" + age + ",\"gender\":\"" + gender + "\",\"churchName\":\"" + church
                + "\",\"place\":\"" + place + "\",\"attendanceDates\":" + days
                + (type == null ? "" : ",\"accommodationType\":\"" + type + "\",\"accommodationNights\":" + nights)
                + (dorm == null ? "" : ",\"matDormitory\":\"" + dorm + "\"") + "}";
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
}
