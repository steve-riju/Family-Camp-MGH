package com.family.camp.report;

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
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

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

/**
 * docs/12 reports over committed bookings: A8 (unpaid never counted), participant-day and participant-night
 * counting, church grouping, money totals that reconcile, filters, exports equal to the screen, formula
 * neutralisation and export auditing.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIf("com.family.camp.FamilyCampBackendApplicationTests#databaseConfigured")
class ReportFlowTest {

    static final String KEY_SECRET = "test-key-secret";
    static final String R = "/api/v1/admin/reports";
    static final String BUILDING = "Report Test Block";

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
    void setUp() throws Exception {
        rateLimiter.clear();
        db = new BookingDbSupport(jdbcTemplate);
        db.openRegistration();
        admin = admins.createAdmin("rep-" + UUID.randomUUID().toString().substring(0, 8));
        when(gateway.createOrder(anyLong(), anyString(), anyString(), any()))
                .thenAnswer(inv -> "order_R" + orderSeq.incrementAndGet() + "XYZW");
        long building = admin(post("/api/v1/admin/buildings"), "{\"name\":\"" + BUILDING + "\",\"sortOrder\":1}");
        long floor = admin(post("/api/v1/admin/buildings/" + building + "/floors"), "{\"name\":\"Ground\",\"sortOrder\":0}");
        room(floor, "F1", "FAMILY", 2, 2, 0);
        room(floor, "M1", "MALE", 3, 0, 3);
        room(floor, "W1", "FEMALE", 1, 0, 1);
    }

    long admin(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder req, String body) throws Exception {
        return json.readTree(mvc.perform(req.with(as(admin)).with(xsrf()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().is2xxSuccessful()).andReturn().getResponse().getContentAsString()).path("data").path("id").asLong();
    }

    void room(long floor, String code, String policy, int capacity, int beds, int mats) throws Exception {
        admin(post("/api/v1/admin/floors/" + floor + "/rooms"), "{\"roomCode\":\"" + code + "\",\"genderPolicy\":\"" + policy
                + "\",\"physicalCapacity\":" + capacity + ",\"bedStock\":" + beds + ",\"matStock\":" + mats + "}");
    }

    @AfterEach
    void tearDown() {
        db.restore();
        jdbcTemplate.update("DELETE r FROM room r JOIN floor f ON f.id = r.floor_id JOIN building b ON b.id = f.building_id WHERE b.name = ?", BUILDING);
        jdbcTemplate.update("DELETE f FROM floor f JOIN building b ON b.id = f.building_id WHERE b.name = ?", BUILDING);
        jdbcTemplate.update("DELETE FROM building WHERE name = ?", BUILDING);
        jdbcTemplate.update("DELETE FROM audit_log WHERE admin_user_id = ?", admin.getId());
        jdbcTemplate.update("DELETE FROM admin_user WHERE id = ?", admin.getId());
    }

    // ------------------------------------------------------------------ helpers

    static String person(String name, int age, String gender, String church, String place, String dates, String type,
            String dorm, String nights) {
        return "{\"fullName\":\"" + name + "\",\"age\":" + age + ",\"gender\":\"" + gender + "\",\"churchName\":\"" + church
                + "\",\"place\":\"" + place + "\",\"attendanceDates\":" + dates
                + (type == null ? "" : ",\"accommodationType\":\"" + type + "\",\"accommodationNights\":" + nights)
                + (dorm == null ? "" : ",\"matDormitory\":\"" + dorm + "\"") + "}";
    }

    String booking(String mobile, boolean pay, String... participants) throws Exception {
        String body = "{\"primaryMobile\":\"" + mobile + "\",\"confirmMobile\":\"" + mobile + "\","
                + "\"preferredLanguage\":\"en\",\"termsAccepted\":true,\"participants\":[" + String.join(",", participants) + "]}";
        JsonNode d = json.readTree(mvc.perform(post("/api/v1/public/bookings").contentType(MediaType.APPLICATION_JSON)
                .content(body).header("Idempotency-Key", UUID.randomUUID().toString())).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("data");
        String ref = d.path("bookingReference").asString();
        if (pay) {
            String orderId = d.path("razorpay").path("orderId").asString();
            String paymentId = "pay_" + ref.substring(5) + "QRST";
            long amount = payable(ref);
            when(gateway.fetchPayment(paymentId)).thenReturn(new ProviderPayment(paymentId, orderId, "captured", amount, "INR", "upi", null, null));
            mvc.perform(post("/api/v1/public/payments/razorpay/verify").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"bookingReference\":\"" + ref + "\",\"razorpayOrderId\":\"" + orderId + "\",\"razorpayPaymentId\":\""
                            + paymentId + "\",\"razorpaySignature\":\"" + hmac(orderId + "|" + paymentId) + "\"}"))
                    .andExpect(jsonPath("$.data.result").value("CONFIRMED"));
        }
        return ref;
    }

    long payable(String ref) {
        return jdbcTemplate.queryForObject("SELECT payable_total_paise FROM booking WHERE public_reference = ?", Long.class, ref);
    }

    static String hmac(String data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(KEY_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
    }

    JsonNode report(String code, String query) throws Exception {
        return json.readTree(mvc.perform(get(R + "/" + code + (query.isEmpty() ? "" : "?" + query)).with(as(admin)))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
    }

    static JsonNode section(JsonNode report, int i) {
        return report.path("sections").get(i);
    }

    static List<String> column(JsonNode section, int col) {
        List<String> out = new ArrayList<>();
        section.path("rows").forEach(r -> out.add(r.get(col).isNull() ? null : r.get(col).asString()));
        return out;
    }

    static long stat(JsonNode report, String label) {
        for (JsonNode s : report.path("stats")) {
            if (s.path("label").asString().equals(label)) {
                return s.path("value").asLong();
            }
        }
        throw new AssertionError("no stat " + label);
    }

    // ------------------------------------------------------------------ tests

    @Test
    void reportsCountOnlyPaidBookingsAndReconcile() throws Exception {
        String a = booking("9876543210", true,
                person("Ravi", 40, "MALE", "MGH  Madurai", "Madurai", "[\"2027-01-15\",\"2027-01-16\",\"2027-01-17\"]",
                        "MAT", "MALE", "[\"2027-01-15\",\"2027-01-16\"]"),
                person("Anu", 8, "FEMALE", "mgh madurai", "madurai", "[\"2027-01-15\",\"2027-01-16\"]",
                        "BED", null, "[\"2027-01-15\"]"));
        String b = booking("9876543211", true,
                person("Priya", 30, "FEMALE", "Grace Church", "Theni", "[\"2027-01-15\"]", null, null, null));
        booking("9876543212", false, // unpaid: never in any report (A8)
                person("Unpaid Person", 50, "MALE", "MGH Madurai", "Madurai", "[\"2027-01-15\"]", "MAT", "MALE", "[\"2027-01-15\"]"));
        long paid = payable(a) + payable(b);

        JsonNode catalog = json.readTree(mvc.perform(get(R).with(as(admin))).andReturn().getResponse().getContentAsString()).path("data");
        assertThat(catalog.path("reports")).hasSize(15); // V14 adds "gifts"
        assertThat(catalog.path("days")).hasSize(3);
        assertThat(catalog.path("nights")).hasSize(2);

        JsonNode summary = report("summary", "");
        assertThat(stat(summary, "Bookings")).isEqualTo(2);
        assertThat(stat(summary, "Participants")).isEqualTo(3);
        assertThat(stat(summary, "Children")).isEqualTo(1);
        assertThat(stat(summary, "Payable")).isEqualTo(paid);
        assertThat(section(summary, 0).path("totals").get(5).asLong()).isEqualTo(paid);
        assertThat(summary.path("filters").path("Bookings").asString()).startsWith("Registered");

        JsonNode reg = report("registrations", "");
        assertThat(column(section(reg, 0), 0)).containsExactlyInAnyOrder("Ravi", "Anu", "Priya");
        assertThat(column(report("registrations", "ageClass=CHILD").path("sections").get(0), 0)).containsExactly("Anu");
        assertThat(column(report("registrations", "accommodation=NONE").path("sections").get(0), 0)).containsExactly("Priya");
        assertThat(column(report("registrations", "day=2027-01-16").path("sections").get(0), 0)).containsExactlyInAnyOrder("Ravi", "Anu");
        assertThat(column(report("registrations", "q=theni").path("sections").get(0), 0)).containsExactly("Priya");

        JsonNode att = report("attendance", "");
        assertThat(att.path("sections")).hasSize(3);
        assertThat(section(att, 0).path("rows")).hasSize(3);
        assertThat(section(att, 1).path("rows")).hasSize(2);
        assertThat(section(att, 2).path("rows")).hasSize(1);
        assertThat(report("attendance", "day=2027-01-17").path("sections")).hasSize(1);

        JsonNode churches = section(report("churches", ""), 0);
        assertThat(churches.path("rows")).hasSize(2);
        assertThat(churches.path("rows").get(0).get(3).asLong()).isEqualTo(2);   // participants
        assertThat(churches.path("rows").get(0).get(6).asLong()).isEqualTo(2);   // two spellings kept visible

        JsonNode ages = report("ages", "");
        assertThat(stat(ages, "Adults (13 and over)")).isEqualTo(2);
        assertThat(stat(ages, "Children (12 and under)")).isEqualTo(1);
        assertThat(section(ages, 1).path("totals").get(3).asLong()).isEqualTo(6); // participant-days: 3 + 2 + 1

        JsonNode acc = section(report("accommodation", "night=2027-01-15"), 0);
        assertThat(acc.path("rows")).hasSize(3);
        for (JsonNode r : acc.path("rows")) {
            assertThat(r.get(11).asString()).isEqualTo("Yes");
            long expected = r.get(1).asString().startsWith("Mat, men") || r.get(1).asString().startsWith("Bed") ? 1 : 0;
            assertThat(r.get(3).asLong()).as(r.get(1).asString()).isEqualTo(expected); // unpaid hold not counted as paid
        }

        JsonNode stay = report("stay", "");
        assertThat(stat(stay, "One night")).isEqualTo(1);
        assertThat(stat(stay, "Both nights")).isEqualTo(1);

        JsonNode pay = report("payments", "");
        assertThat(section(pay, 0).path("rows")).hasSize(2);
        assertThat(stat(pay, "Captured amount")).isEqualTo(paid);
        assertThat(column(section(pay, 0), 4)).allMatch(p -> p.startsWith("pay_\u2026") && p.endsWith("QRST"));

        JsonNode money = report("subsidies", "");
        JsonNode booked = section(money, 0).path("rows");
        long gross = booked.get(1).get(1).asLong();
        long subsidy = booked.get(2).get(1).asLong();
        assertThat(booked.get(3).get(1).asLong()).isZero(); // nobody waived the subsidy
        assertThat(booked.get(4).get(1).asLong()).isEqualTo(gross - subsidy);
        assertThat(booked.get(5).get(1).asLong()).isZero(); // no gift offerings
        assertThat(booked.get(6).get(1).asLong()).isEqualTo(paid);
        assertThat(stat(money, "Net collections")).isEqualTo(paid);
        assertThat(stat(money, "Still to collect")).isZero();
        assertThat(stat(money, "Gift offerings")).isZero();
        assertThat(section(money, 4).path("totals").get(3).asLong()).isEqualTo(gross);
        assertThat(section(money, 4).path("totals").get(5).asLong()).isZero();
        assertThat(section(money, 4).path("totals").get(6).asLong()).isEqualTo(gross - subsidy);

        assertThat(stat(report("refunds", ""), "Cancelled bookings")).isZero();

        JsonNode alloc = report("allocations", "");
        assertThat(stat(alloc, "Nights with a room")).isZero();
        assertThat(stat(alloc, "Nights waiting")).isEqualTo(3); // Ravi x2 + Anu; the unpaid hold never waits
        assertThat(column(section(report("allocations", "accommodation=BED"), 1), 2)).containsExactly("Anu");
    }

    @Test
    void exportsMatchTheScreenAreNeutralisedAndAudited() throws Exception {
        booking("9876543213", true,
                person("Meena", 33, "FEMALE", "=HYPERLINK(1)", "@Town", "[\"2027-01-15\"]", null, null, null),
                person("Kavin", 5, "MALE", "=HYPERLINK(1)", "@Town", "[\"2027-01-15\"]", null, null, null));

        byte[] xlsx = mvc.perform(get(R + "/export?report=registrations&format=xlsx").with(as(admin)))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Disposition", org.hamcrest.Matchers.containsString("family-camp-registrations-")))
                .andReturn().getResponse().getContentAsByteArray();
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            assertThat(wb.getSheetName(0)).isEqualTo("Report");
            assertThat(wb.getSheetName(1)).isEqualTo("Participants");
            assertThat(wb.getSheetAt(1).getLastRowNum()).isEqualTo(2); // header + 2 participants
            assertThat(wb.getSheetAt(1).getRow(1).getCell(4).getStringCellValue()).isEqualTo("'=HYPERLINK(1)");
        }

        String csv = mvc.perform(get(R + "/export?report=churches&format=csv").with(as(admin)))
                .andExpect(status().isOk())
                .andExpect(header().string("Content-Type", org.hamcrest.Matchers.startsWith("text/csv")))
                .andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(csv).startsWith("\uFEFFChurch and place summary");
        assertThat(csv).contains("Church,Place,Bookings,Participants,Adults,Children,Spellings");
        assertThat(csv).contains("'=HYPERLINK(1),'@Town,1,2,1,1,1");

        assertThat(db.count("SELECT COUNT(*) FROM audit_log WHERE action = 'REPORT_EXPORTED' AND admin_user_id = ?", admin.getId()))
                .isEqualTo(2);
        JsonNode audit = report("audit", "q=report exported");
        assertThat(column(section(audit, 0), 2)).containsOnly("Report exported");
        assertThat(column(section(audit, 0), 4)).containsExactly("churches", "registrations");
    }

    /** Every report exports in both formats; a "Total" label in a date column is written as text (no 500). */
    @Test
    void everyReportExportsIncludingTotalsUnderDateColumns() throws Exception {
        booking("9876543214", true,
                person("Ravi", 40, "MALE", "MGH", "Madurai", "[\"2027-01-15\",\"2027-01-16\"]",
                        "MAT", "MALE", "[\"2027-01-15\",\"2027-01-16\"]"));
        JsonNode catalog = json.readTree(mvc.perform(get(R).with(as(admin))).andReturn().getResponse().getContentAsString()).path("data");
        for (JsonNode r : catalog.path("reports")) {
            String code = r.path("code").asText();
            for (String format : List.of("xlsx", "csv")) {
                mvc.perform(get(R + "/export?report=" + code + "&format=" + format).with(as(admin)))
                        .andExpect(status().isOk());
            }
        }
        byte[] xlsx = mvc.perform(get(R + "/export?report=summary&format=xlsx").with(as(admin)))
                .andReturn().getResponse().getContentAsByteArray();
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            boolean found = false;
            for (int i = 0; i < wb.getNumberOfSheets(); i++) {
                for (org.apache.poi.ss.usermodel.Row row : wb.getSheetAt(i)) {
                    org.apache.poi.ss.usermodel.Cell c = row.getCell(0);
                    found |= c != null && c.getCellType() == org.apache.poi.ss.usermodel.CellType.STRING
                            && "Total".equals(c.getStringCellValue());
                }
            }
            assertThat(found).as("Total row label written as text").isTrue();
        }
    }

    @Test
    void badFiltersAndUnknownReportsAreRejectedAndAdminsOnly() throws Exception {
        mvc.perform(get(R + "/summary?status=PENDING_PAYMENT").with(as(admin))).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error.fieldErrors.status").exists());
        mvc.perform(get(R + "/attendance?day=2027-01-20").with(as(admin))).andExpect(status().isBadRequest());
        mvc.perform(get(R + "/summary?from=2027-01-10&to=2027-01-01").with(as(admin))).andExpect(status().isBadRequest());
        mvc.perform(get(R + "/nope").with(as(admin))).andExpect(status().isNotFound());
        mvc.perform(get(R + "/export?report=summary&format=pdf").with(as(admin))).andExpect(status().isBadRequest());
        mvc.perform(get(R + "/summary")).andExpect(status().isUnauthorized());
        mvc.perform(get(R + "/export?report=summary")).andExpect(status().isUnauthorized());
    }
}
