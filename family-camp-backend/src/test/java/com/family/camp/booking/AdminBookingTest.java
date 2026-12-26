package com.family.camp.booking;

import static com.family.camp.support.AdminTestSupport.as;
import static com.family.camp.support.AdminTestSupport.xsrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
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

/** Admin booking search, detail, audited contact reveal and XLSX export over committed bookings. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIf("com.family.camp.FamilyCampBackendApplicationTests#databaseConfigured")
class AdminBookingTest {

    static final String ALL_DATES = "[\"2027-01-15\",\"2027-01-16\",\"2027-01-17\"]";
    static final String BASE = "/api/v1/admin/bookings";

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
        db.setPoolTotals(5);
        admin = admins.createAdmin("bookings-" + UUID.randomUUID().toString().substring(0, 8));
        when(gateway.createOrder(anyLong(), anyString(), anyString(), any()))
                .thenAnswer(inv -> "order_B" + orderSeq.incrementAndGet());
    }

    @AfterEach
    void tearDown() {
        jdbcTemplate.update("DELETE FROM audit_log WHERE admin_user_id = ?", admin.getId());
        jdbcTemplate.update("DELETE FROM admin_user WHERE id = ?", admin.getId());
        db.restore();
    }

    // ------------------------------------------------------------------ helpers

    static String booking(String mobile, String email, String name, String church) {
        String adult = "{\"fullName\":\"" + name + "\",\"age\":40,\"gender\":\"FEMALE\",\"churchName\":\"" + church + "\","
                + "\"place\":\"Madurai\",\"attendanceDates\":" + ALL_DATES + ",\"accommodationType\":\"BED\","
                + "\"accommodationNights\":[\"2027-01-15\",\"2027-01-16\"]}";
        String child = "{\"fullName\":\"Child of " + name + "\",\"age\":7,\"gender\":\"MALE\",\"churchName\":\"" + church + "\","
                + "\"place\":\"Madurai\",\"attendanceDates\":[\"2027-01-16\"]}";
        return "{\"primaryMobile\":\"" + mobile + "\",\"confirmMobile\":\"" + mobile + "\""
                + (email == null ? "" : ",\"email\":\"" + email + "\"")
                + ",\"preferredLanguage\":\"en\",\"termsAccepted\":true,\"participants\":[" + adult + "," + child + "]}";
    }

    JsonNode create(String body) throws Exception {
        String res = mvc.perform(post("/api/v1/public/bookings").contentType(MediaType.APPLICATION_JSON)
                        .header("Idempotency-Key", UUID.randomUUID().toString()).content(body))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return json.readTree(res).path("data");
    }

    String createPaid(String body, String paymentId) throws Exception {
        JsonNode b = create(body);
        String ref = b.path("bookingReference").asString();
        String orderId = b.path("razorpay").path("orderId").asString();
        long amount = b.path("amount").asLong();
        when(gateway.fetchPayment(paymentId))
                .thenReturn(new ProviderPayment(paymentId, orderId, "captured", amount, "INR", "upi", null, null));
        String verify = "{\"bookingReference\":\"" + ref + "\",\"razorpayOrderId\":\"" + orderId + "\",\"razorpayPaymentId\":\""
                + paymentId + "\",\"razorpaySignature\":\"" + hmac(orderId + "|" + paymentId) + "\"}";
        mvc.perform(post("/api/v1/public/payments/razorpay/verify").contentType(MediaType.APPLICATION_JSON).content(verify))
                .andExpect(jsonPath("$.data.result").value("CONFIRMED"));
        return ref;
    }

    JsonNode list(String query) throws Exception {
        String res = mvc.perform(get(BASE + query).with(as(admin))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(res).path("data");
    }

    JsonNode search(String q) throws Exception {
        String res = mvc.perform(get(BASE).param("q", q).with(as(admin))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        return json.readTree(res).path("data");
    }

    static String hmac(String data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec("test-key-secret".getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
    }

    // ------------------------------------------------------------------ list and search

    @Test
    void listRequiresAdminAndHidesUnpaidByDefault() throws Exception {
        mvc.perform(get(BASE)).andExpect(status().isUnauthorized());
        String paid = createPaid(booking("98765 43210", "anita@example.com", "Anita Paul", "Grace Church"), "pay_B1");
        create(booking("91234 56789", null, "Unpaid Person", "Hope Church"));

        JsonNode page = list("");
        assertThat(page.path("total").asLong()).isEqualTo(1);
        JsonNode row = page.path("items").get(0);
        assertThat(row.path("reference").asString()).isEqualTo(paid);
        assertThat(row.path("maskedMobile").asString()).isEqualTo("+91 ••••••3210");
        assertThat(row.path("leadName").asString()).isEqualTo("Anita Paul");
        assertThat(row.path("participants").asInt()).isEqualTo(2);
        assertThat(row.path("children").asInt()).isEqualTo(1);
        assertThat(row.path("accommodationNights").asInt()).isEqualTo(2);
        assertThat(row.path("paid").asLong()).isEqualTo(row.path("payable").asLong());
        assertThat(row.path("createdAt").asString()).endsWith("+05:30");
        assertThat(row.toString()).doesNotContain("9876543210");

        assertThat(list("?includeUnpaid=true").path("total").asLong()).isEqualTo(2);
        assertThat(list("?status=PENDING_PAYMENT").path("items").get(0).path("leadName").asString()).isEqualTo("Unpaid Person");
    }

    @Test
    void searchesByReferenceNameChurchAndMobile() throws Exception {
        String a = createPaid(booking("98765 43210", null, "Anita Paul", "Grace Church"), "pay_S1");
        createPaid(booking("91234 56789", null, "Ravi Kumar", "Hope Church"), "pay_S2");

        assertThat(list("?q=" + a.substring(0, 8)).path("items").get(0).path("reference").asString()).isEqualTo(a);
        assertThat(list("?q=ravi").path("items").get(0).path("leadName").asString()).isEqualTo("Ravi Kumar");
        assertThat(list("?q=grace").path("total").asLong()).isEqualTo(1);
        assertThat(list("?q=Child of").path("total").asLong()).isEqualTo(2);
        assertThat(search("+919876543210").path("items").get(0).path("reference").asString()).isEqualTo(a);
        assertThat(list("?q=56789").path("items").get(0).path("leadName").asString()).isEqualTo("Ravi Kumar");
        assertThat(search("100%").path("total").asLong()).isZero(); // LIKE wildcards are literal
        assertThat(list("?accommodation=NONE").path("total").asLong()).isZero();
        assertThat(list("?accommodation=BED&night=2027-01-16").path("total").asLong()).isEqualTo(2);

        JsonNode firstPage = list("?size=1&sort=reference,asc");
        assertThat(firstPage.path("total").asLong()).isEqualTo(2);
        assertThat(firstPage.path("items")).hasSize(1);

        mvc.perform(get(BASE + "?status=NOPE").with(as(admin))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fieldErrors.status").exists());
        mvc.perform(get(BASE + "?sort=primary_mobile").with(as(admin))).andExpect(status().isBadRequest());
    }

    // ------------------------------------------------------------------ detail and contact

    @Test
    void detailShowsParticipantsChargesAndPaymentsWithMaskedContact() throws Exception {
        String ref = createPaid(booking("98765 43210", "anita@example.com", "Anita Paul", "Grace Church"), "pay_D1");

        String res = mvc.perform(get(BASE + "/" + ref.toLowerCase()).with(as(admin))).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        JsonNode d = json.readTree(res).path("data");
        assertThat(d.path("bookingStatus").asString()).isEqualTo("CONFIRMED");
        assertThat(d.path("maskedMobile").asString()).isEqualTo("+91 ••••••3210");
        assertThat(d.path("maskedEmail").asString()).isEqualTo("an•••@example.com");
        assertThat(res).doesNotContain("anita@example.com").doesNotContain("9876543210");

        JsonNode adult = d.path("participants").get(0);
        assertThat(adult.path("attendanceDates")).hasSize(3);
        assertThat(adult.path("nights")).hasSize(2);
        assertThat(adult.path("nights").get(0).path("status").asString()).isEqualTo("CONFIRMED");
        assertThat(adult.path("nights").get(0).path("room").isNull()).isTrue();
        long participantsPayable = 0;
        for (JsonNode p : d.path("participants")) {
            participantsPayable += p.path("charge").path("payable").asLong();
        }
        assertThat(participantsPayable).isEqualTo(d.path("totals").path("payable").asLong());
        assertThat(d.path("financials").path("captured").asLong()).isEqualTo(d.path("totals").path("payable").asLong());
        assertThat(d.path("financials").path("balance").asLong()).isZero();

        JsonNode attempt = d.path("paymentAttempts").get(0);
        assertThat(attempt.path("orderStatus").asString()).isEqualTo("PAID");
        assertThat(attempt.path("transactions").get(0).path("providerPaymentId").asString()).isEqualTo("pay_D1");
        assertThat(d.path("emails")).hasSize(2);
        assertThat(d.path("emails").get(0).toString()).doesNotContain("@");

        mvc.perform(get(BASE + "/FC27-NOPE99").with(as(admin))).andExpect(status().isNotFound());
    }

    @Test
    void contactRevealNeedsCsrfAndIsAudited() throws Exception {
        String ref = createPaid(booking("98765 43210", "anita@example.com", "Anita Paul", "Grace Church"), "pay_C1");

        mvc.perform(post(BASE + "/" + ref + "/contact").with(as(admin))).andExpect(status().isForbidden());
        assertThat(db.count("SELECT COUNT(*) FROM audit_log WHERE action = 'CONTACT_REVEALED'")).isZero();

        mvc.perform(post(BASE + "/" + ref + "/contact").with(as(admin)).with(xsrf()))
                .andExpect(status().isOk())
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(jsonPath("$.data.primaryMobile").value("+919876543210"))
                .andExpect(jsonPath("$.data.email").value("anita@example.com"));
        assertThat(db.count("SELECT COUNT(*) FROM audit_log WHERE action = 'CONTACT_REVEALED' AND entity_id = ? "
                + "AND admin_user_id = ?", ref, admin.getId())).isEqualTo(1);
    }

    // ------------------------------------------------------------------ export

    @Test
    void exportMatchesTheFilteredListMasksContactByDefaultAndIsAudited() throws Exception {
        String a = createPaid(booking("98765 43210", "anita@example.com", "Anita Paul", "Grace Church"), "pay_E1");
        createPaid(booking("91234 56789", null, "Ravi Kumar", "Hope Church"), "pay_E2");
        create(booking("90000 11111", null, "Unpaid Person", "Hope Church"));

        byte[] file = mvc.perform(get(BASE + "/export?q=grace").with(as(admin)))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", AdminBookingController.XLSX.toString()))
                .andExpect(header().string("Cache-Control", "no-store"))
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.startsWith("attachment; filename=\"family-camp-bookings-")))
                .andReturn().getResponse().getContentAsByteArray();
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(file))) {
            Sheet bookings = wb.getSheet("Bookings");
            assertThat(bookings.getLastRowNum()).isEqualTo(1); // header + 1 matching booking
            assertThat(bookings.getRow(1).getCell(0).getStringCellValue()).isEqualTo(a);
            assertThat(bookings.getRow(0).getCell(20).getStringCellValue()).isEqualTo("Mobile (masked)");
            assertThat(bookings.getRow(1).getCell(20).getStringCellValue()).isEqualTo("+91 ••••••3210");
            Sheet participants = wb.getSheet("Participants");
            assertThat(participants.getLastRowNum()).isEqualTo(2);
            assertThat(participants.getRow(1).getCell(2).getStringCellValue()).isEqualTo("Anita Paul");
            assertThat(wb.getSheet("Export info")).isNotNull();
        }
        assertThat(db.count("SELECT COUNT(*) FROM audit_log WHERE action = 'REPORT_EXPORTED' "
                + "AND JSON_EXTRACT(after_data, '$.includeContact') = false AND JSON_EXTRACT(after_data, '$.bookings') = 1")).isEqualTo(1);

        byte[] withContact = mvc.perform(get(BASE + "/export?includeContact=true").with(as(admin)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsByteArray();
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(withContact))) {
            Sheet bookings = wb.getSheet("Bookings");
            assertThat(bookings.getLastRowNum()).isEqualTo(2); // unpaid hidden, as on the default list
            assertThat(bookings.getRow(0).getCell(20).getStringCellValue()).isEqualTo("Mobile");
            assertThat(bookings.getRow(0).getCell(16).getStringCellValue()).isEqualTo("Gift offering (₹)");
        }
        assertThat(db.count("SELECT COUNT(*) FROM audit_log WHERE action = 'REPORT_EXPORTED' "
                + "AND JSON_EXTRACT(after_data, '$.includeContact') = true")).isEqualTo(1);
    }

    @Test
    void spreadsheetFormulaInjectionIsNeutralised() {
        assertThat(BookingExportService.safe("=HYPERLINK(\"x\")")).isEqualTo("'=HYPERLINK(\"x\")");
        assertThat(BookingExportService.safe("+1+cmd")).isEqualTo("'+1+cmd");
        assertThat(BookingExportService.safe("+919876543210")).isEqualTo("+919876543210"); // phone: quote-prefixed cell instead
        assertThat(BookingExportService.safe("-1")).isEqualTo("'-1");
        assertThat(BookingExportService.safe("@cmd")).isEqualTo("'@cmd");
        assertThat(BookingExportService.safe("Grace Church")).isEqualTo("Grace Church");
    }
}
