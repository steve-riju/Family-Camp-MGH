package com.family.camp.perf;

import static com.family.camp.support.AdminTestSupport.as;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.RequestBuilder;

import com.family.camp.admin.AdminUser;
import com.family.camp.common.ratelimit.RateLimiter;
import com.family.camp.payment.RazorpayGateway;
import com.family.camp.payment.RazorpayGateway.ProviderPayment;
import com.family.camp.support.AdminTestSupport;
import com.family.camp.support.BookingDbSupport;

import tools.jackson.databind.ObjectMapper;

/**
 * N+1 guard: counts JDBC statements per request (JPA and JdbcTemplate alike) and checks that list, detail, report
 * and public endpoints issue the same number of statements with 2 bookings as with 8. Prints the counts.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIf("com.family.camp.FamilyCampBackendApplicationTests#databaseConfigured")
class QueryEfficiencyTest {

    static final String KEY_SECRET = "test-key-secret";
    static final AtomicLong STATEMENTS = new AtomicLong();

    @TestConfiguration
    static class CountingDataSource {
        @Bean
        static BeanPostProcessor statementCounter() {
            return new BeanPostProcessor() {
                @Override
                public Object postProcessAfterInitialization(Object bean, String name) {
                    if (!(bean instanceof DataSource ds)) {
                        return bean;
                    }
                    return Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[] { DataSource.class },
                            (p, m, args) -> {
                                Object r = invoke(ds, m, args);
                                return r instanceof Connection c ? wrap(c) : r;
                            });
                }
            };
        }

        static Connection wrap(Connection c) {
            return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[] { Connection.class },
                    (p, m, args) -> {
                        String n = m.getName();
                        if (n.equals("prepareStatement") || n.equals("createStatement") || n.equals("prepareCall")) {
                            STATEMENTS.incrementAndGet();
                        }
                        if (n.equals("unwrap") && args != null && args[0] == Connection.class) {
                            return c;
                        }
                        return invoke(c, m, args);
                    });
        }

        static Object invoke(Object target, java.lang.reflect.Method m, Object[] args) throws Throwable {
            try {
                return m.invoke(target, args);
            } catch (java.lang.reflect.InvocationTargetException e) {
                throw e.getCause();
            }
        }
    }

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired RateLimiter rateLimiter;
    @Autowired AdminTestSupport admins;
    @Autowired ObjectMapper json;
    @MockitoBean RazorpayGateway gateway;

    BookingDbSupport db;
    AdminUser admin;
    final AtomicInteger orderSeq = new AtomicInteger();
    final AtomicInteger mobileSeq = new AtomicInteger(1000);
    String someRef;

    @BeforeEach
    void setUp() {
        rateLimiter.clear();
        db = new BookingDbSupport(jdbcTemplate);
        db.openRegistration();
        db.setPoolTotals(40);
        admin = admins.createAdmin("perf-" + UUID.randomUUID().toString().substring(0, 8));
        when(gateway.createOrder(anyLong(), anyString(), anyString(), any()))
                .thenAnswer(inv -> "order_Q" + orderSeq.incrementAndGet());
    }

    @AfterEach
    void tearDown() {
        db.restore();
        jdbcTemplate.update("DELETE FROM audit_log WHERE admin_user_id = ?", admin.getId());
        jdbcTemplate.update("DELETE FROM admin_user WHERE id = ?", admin.getId());
    }

    @Test
    void statementCountDoesNotGrowWithData() throws Exception {
        for (int i = 0; i < 2; i++) {
            paidBooking();
        }
        Map<String, Long> small = measure();
        for (int i = 0; i < 6; i++) {
            paidBooking();
        }
        Map<String, Long> large = measure();
        StringBuilder report = new StringBuilder("\nStatements per request (2 bookings -> 8 bookings):\n");
        small.forEach((k, v) -> report.append(String.format("  %-48s %3d -> %3d%n", k, v, large.get(k))));
        System.out.println(report);
        assertThat(large).as("statements per request must not grow with the number of bookings").isEqualTo(small);
    }

    private Map<String, Long> measure() throws Exception {
        rateLimiter.clear();
        Map<String, Long> out = new LinkedHashMap<>();
        out.put("GET  /public/camp", count(get("/api/v1/public/camp")));
        out.put("GET  /public/pricing", count(get("/api/v1/public/pricing")));
        out.put("GET  /public/availability", count(get("/api/v1/public/availability")));
        out.put("POST /public/booking-quotes", count(post("/api/v1/public/booking-quotes")
                .contentType(MediaType.APPLICATION_JSON).content(bookingBody("9876500001"))));
        out.put("POST /public/bookings/lookup", count(post("/api/v1/public/bookings/lookup")
                .contentType(MediaType.APPLICATION_JSON).content("{\"mobile\":\"9876501000\"}")));
        out.put("GET  /admin/dashboard/summary", count(get("/api/v1/admin/dashboard/summary").with(as(admin))));
        out.put("GET  /admin/bookings", count(get("/api/v1/admin/bookings").with(as(admin))));
        out.put("GET  /admin/bookings/{ref}", count(get("/api/v1/admin/bookings/" + someRef).with(as(admin))));
        out.put("GET  /admin/participants", count(get("/api/v1/admin/participants").with(as(admin))));
        out.put("GET  /admin/accommodation/unallocated", count(get("/api/v1/admin/accommodation/unallocated").with(as(admin))));
        out.put("GET  /admin/notifications", count(get("/api/v1/admin/notifications").with(as(admin))));
        out.put("GET  /admin/payment-reviews", count(get("/api/v1/admin/payment-reviews").with(as(admin))));
        out.put("GET  /admin/admins", count(get("/api/v1/admin/admins").with(as(admin))));
        for (String code : List.of("summary", "registrations", "attendance", "churches", "ages", "duplicates",
                "accommodation", "rooms", "stay", "allocations", "payments")) {
            out.put("GET  /admin/reports/" + code, count(get("/api/v1/admin/reports/" + code).with(as(admin))));
        }
        return out;
    }

    private long count(RequestBuilder request) throws Exception {
        STATEMENTS.set(0);
        mvc.perform(request).andExpect(status().isOk());
        return STATEMENTS.get();
    }

    private String bookingBody(String mobile) {
        String adult = "{\"fullName\":\"Perf Adult " + mobile.substring(6) + "\",\"age\":40,\"gender\":\"MALE\",\"churchName\":\"MGH\","
                + "\"place\":\"Madurai\",\"attendanceDates\":[\"2027-01-15\",\"2027-01-16\"],\"accommodationType\":\"MAT\","
                + "\"matDormitory\":\"MALE\",\"accommodationNights\":[\"2027-01-15\",\"2027-01-16\"]}";
        String child = "{\"fullName\":\"Perf Child " + mobile.substring(6) + "\",\"age\":7,\"gender\":\"FEMALE\",\"churchName\":\"MGH\","
                + "\"place\":\"Madurai\",\"attendanceDates\":[\"2027-01-15\"]}";
        return "{\"primaryMobile\":\"" + mobile + "\",\"confirmMobile\":\"" + mobile + "\",\"email\":\"p@example.com\","
                + "\"preferredLanguage\":\"en\",\"termsAccepted\":true,\"participants\":[" + adult + "," + child + "]}";
    }

    private void paidBooking() throws Exception {
        String mobile = "987650" + mobileSeq.getAndIncrement();
        var d = json.readTree(mvc.perform(post("/api/v1/public/bookings").contentType(MediaType.APPLICATION_JSON)
                .content(bookingBody(mobile)).header("Idempotency-Key", UUID.randomUUID().toString()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
        String ref = d.path("bookingReference").asString();
        String orderId = d.path("razorpay").path("orderId").asString();
        String paymentId = "pay_" + ref.substring(5);
        long amount = jdbcTemplate.queryForObject("SELECT payable_total_paise FROM booking WHERE public_reference = ?", Long.class, ref);
        when(gateway.fetchPayment(paymentId)).thenReturn(new ProviderPayment(paymentId, orderId, "captured", amount, "INR", "upi", null, null));
        mvc.perform(post("/api/v1/public/payments/razorpay/verify").contentType(MediaType.APPLICATION_JSON)
                .content("{\"bookingReference\":\"" + ref + "\",\"razorpayOrderId\":\"" + orderId + "\",\"razorpayPaymentId\":\""
                        + paymentId + "\",\"razorpaySignature\":\"" + hmac(orderId + "|" + paymentId) + "\"}"))
                .andExpect(jsonPath("$.data.result").value("CONFIRMED"));
        if (someRef == null) {
            someRef = ref;
        }
        rateLimiter.clear();
    }

    static String hmac(String data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(KEY_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
    }
}
