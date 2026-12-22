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
 * D9 admin edits and cancellations over committed data: preview vs apply, re-pricing into a new revision,
 * inventory release and re-reservation (never overbooking), room release, recorded differences and their
 * manual settlement, audit with booking id, and the customer email.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIf("com.family.camp.FamilyCampBackendApplicationTests#databaseConfigured")
class BookingChangeFlowTest {

    static final String KEY_SECRET = "test-key-secret";
    static final String ALL_DATES = "[\"2027-01-15\",\"2027-01-16\",\"2027-01-17\"]";
    static final String BOTH_NIGHTS = "[\"2027-01-15\",\"2027-01-16\"]";
    static final String BUILDING = "Change Test Block";
    static final String BOOKINGS = "/api/v1/admin/bookings/";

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
    long f1;

    @BeforeEach
    void setUp() throws Exception {
        rateLimiter.clear();
        db = new BookingDbSupport(jdbcTemplate);
        db.openRegistration();
        admin = admins.createAdmin("chg-" + UUID.randomUUID().toString().substring(0, 8));
        when(gateway.createOrder(anyLong(), anyString(), anyString(), any()))
                .thenAnswer(inv -> "order_C" + orderSeq.incrementAndGet());
        long building = data(send(post("/api/v1/admin/buildings"), "{\"name\":\"" + BUILDING + "\",\"sortOrder\":1}")).path("id").asLong();
        long floor = data(send(post("/api/v1/admin/buildings/" + building + "/floors"), "{\"name\":\"Ground\",\"sortOrder\":0}")).path("id").asLong();
        f1 = room(floor, "F1", "FAMILY", 2, 2, 0);
        room(floor, "M1", "MALE", 2, 0, 2);
        room(floor, "W1", "FEMALE", 2, 0, 2);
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

    // ------------------------------------------------------------------ tests

    @Test
    void editPreviewsThenAppliesRepricingReleasingRoomsAndRecordingTheDifference() throws Exception {
        String ref = paidBooking("9876500001", participant("Ravi", 40, "MALE", "MAT", "MALE", BOTH_NIGHTS),
                participant("Anu", 35, "FEMALE", "BED", null, BOTH_NIGHTS));
        long anu = participantId("Anu");
        long ravi = participantId("Ravi");
        send(post("/api/v1/admin/accommodation/allocations"), "{\"accommodationNightIds\":[" + nightId("Anu", "2027-01-15")
                + "],\"roomId\":" + f1 + ",\"note\":\"Initial\"}").andExpect(status().is2xxSuccessful());
        long before = payable(ref);
        int[] bedBefore = db.pool("2027-01-15", "BED", "FAMILY");
        int[] matFemaleBefore = db.pool("2027-01-15", "MAT", "FEMALE");

        // Anu moves from a bed to the women's dormitory on the 15th only; Ravi's name is corrected; a child is added.
        String body = edit(version(ref), "Family asked",
                participantEdit(ravi, "Ravi Kumar", 40, "MALE", "MAT", "MALE", BOTH_NIGHTS),
                participantEdit(anu, "Anu", 35, "FEMALE", "MAT", "FEMALE", "[\"2027-01-15\"]"),
                participantEdit(null, "Kavi", 6, "FEMALE", null, null, "[]"));
        JsonNode preview = data(send(post(BOOKINGS + ref + "/changes/preview"), body).andExpect(status().isOk()));
        assertThat(preview.path("previousPayable").asLong()).isEqualTo(before);
        assertThat(preview.path("difference").asLong())
                .isEqualTo(preview.path("revisedPayable").asLong() - before);
        assertThat(preview.path("canApply").asBoolean()).isTrue();
        assertThat(preview.path("roomsReleased").toString()).contains("Anu: room F1");
        assertThat(preview.path("changes").toString()).contains("Ravi: name Ravi → Ravi Kumar").contains("Add Kavi");
        // The preview changed nothing.
        assertThat(payable(ref)).isEqualTo(before);
        assertThat(db.pool("2027-01-15", "BED", "FAMILY")).isEqualTo(bedBefore);

        // Stale version and missing reason are refused.
        send(patch(BOOKINGS + ref), body.replace("\"version\":" + version(ref), "\"version\":99"))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("CONCURRENT_MODIFICATION"));
        send(patch(BOOKINGS + ref), body.replace("\"reason\":\"Family asked\"", "\"reason\":\" \""))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.fieldErrors.reason").exists());

        JsonNode result = data(send(patch(BOOKINGS + ref), body).andExpect(status().isOk()));
        long revised = payable(ref);
        assertThat(revised).isEqualTo(preview.path("revisedPayable").asLong());
        assertThat(result.path("difference").asLong()).isEqualTo(revised - before);
        assertThat(result.path("settlement").asString()).isEqualTo(BookingChangeService.settlement(revised - before));

        // New revision, revision 1 untouched; three active participants; name updated.
        assertThat(db.count("SELECT current_price_revision FROM booking WHERE public_reference = ?", ref)).isEqualTo(2);
        assertThat(db.count("SELECT COUNT(*) FROM booking_price_snapshot WHERE revision_no = 1")).isEqualTo(1);
        assertThat(db.count("SELECT COUNT(*) FROM participant WHERE participant_status = 'ACTIVE'")).isEqualTo(3);
        assertThat(db.string("SELECT full_name FROM participant WHERE id = ?", ravi)).isEqualTo("Ravi Kumar");
        assertThat(db.count("SELECT COUNT(*) FROM participant_attendance a JOIN participant p ON p.id = a.participant_id "
                + "WHERE p.full_name = 'Kavi'")).isEqualTo(3);

        // Anu: bed nights cancelled, the room released (history kept), one women's mat confirmed.
        assertThat(db.count("SELECT COUNT(*) FROM participant_accommodation_night WHERE participant_id = ? AND status = 'CONFIRMED' "
                + "AND accommodation_type = 'MAT' AND pool_code = 'FEMALE'", anu)).isEqualTo(1);
        assertThat(db.count("SELECT COUNT(*) FROM participant_accommodation_night WHERE participant_id = ? AND status = 'CANCELLED'", anu))
                .isEqualTo(2);
        assertThat(db.count("SELECT COUNT(*) FROM room_allocation WHERE participant_id = ? AND status = 'RELEASED'", anu)).isEqualTo(1);
        assertThat(db.pool("2027-01-15", "BED", "FAMILY")[2]).isEqualTo(bedBefore[2] + 1);
        assertThat(db.pool("2027-01-15", "MAT", "FEMALE")[2]).isEqualTo(matFemaleBefore[2] - 1);
        assertThat(db.count("SELECT COUNT(*) FROM v_inventory_reconciliation WHERE NOT is_consistent")).isZero();

        // Modification, audit (with booking id), email.
        JsonNode detail = getData(BOOKINGS + ref);
        JsonNode mod = detail.path("modifications").get(0);
        assertThat(mod.path("type").asString()).isEqualTo("EDIT");
        assertThat(mod.path("reason").asString()).isEqualTo("Family asked");
        assertThat(mod.path("difference").asLong()).isEqualTo(revised - before);
        assertThat(detail.path("participants").get(0).path("id").asLong()).isEqualTo(ravi);
        assertThat(db.count("SELECT COUNT(*) FROM audit_log a JOIN booking b ON b.id = a.booking_id "
                + "WHERE b.public_reference = ? AND a.action = 'BOOKING_EDITED'", ref)).isEqualTo(1);
        assertThat(db.count("SELECT COUNT(*) FROM audit_log a JOIN booking b ON b.id = a.booking_id "
                + "WHERE b.public_reference = ? AND a.action = 'ROOM_RELEASED'", ref)).isZero(); // released inside the edit
        assertThat(emails(ref)).contains("BOOKING_MODIFIED:PENDING");
        long bookingId = bookingId(ref);
        String key = db.string("SELECT dedupe_key FROM email_outbox WHERE booking_id = ? AND template_code = 'BOOKING_MODIFIED'", bookingId);
        EmailRenderer.Message msg = renderer.render(EmailOutbox.Template.BOOKING_MODIFIED, bookingId, key).orElseThrow();
        assertThat(msg.text()).contains("Kavi").contains("Ravi Kumar").contains("organisers will contact you");

        // Unchanged edit is refused.
        send(patch(BOOKINGS + ref), edit(version(ref), "No-op",
                participantEdit(ravi, "Ravi Kumar", 40, "MALE", "MAT", "MALE", BOTH_NIGHTS),
                participantEdit(anu, "Anu", 35, "FEMALE", "MAT", "FEMALE", "[\"2027-01-15\"]"),
                participantEdit(participantId("Kavi"), "Kavi", 6, "FEMALE", null, null, "[]")))
                .andExpect(status().isBadRequest());
    }

    @Test
    void editMustListEveryParticipantAndNeverOverbooks() throws Exception {
        String ref = paidBooking("9876500002", participant("Mani", 40, "MALE", "MAT", "MALE", BOTH_NIGHTS),
                participant("Selvi", 38, "FEMALE", "MAT", "FEMALE", BOTH_NIGHTS));
        long mani = participantId("Mani");
        long selvi = participantId("Selvi");

        // Dropping Selvi from the list is not allowed (removal = cancellation).
        send(post(BOOKINGS + ref + "/changes/preview"), edit(version(ref), "x",
                participantEdit(mani, "Mani", 40, "MALE", "MAT", "MALE", BOTH_NIGHTS)))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.fieldErrors.participants").exists());

        // Family beds full on the 15th: adding a bed there is previewed as unavailable and refused on apply.
        db.setPoolTotal("2027-01-15", "BED", "FAMILY", 0);
        String body = edit(version(ref), "Wants a bed",
                participantEdit(mani, "Mani", 40, "MALE", "BED", null, BOTH_NIGHTS),
                participantEdit(selvi, "Selvi", 38, "FEMALE", "MAT", "FEMALE", BOTH_NIGHTS));
        JsonNode preview = data(send(post(BOOKINGS + ref + "/changes/preview"), body).andExpect(status().isOk()));
        assertThat(preview.path("canApply").asBoolean()).isFalse();
        assertThat(preview.path("unavailable").toString()).contains("Bed, family room on the night of 15 Jan");
        int[] male = db.pool("2027-01-15", "MAT", "MALE");
        send(patch(BOOKINGS + ref), body).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("INVENTORY_UNAVAILABLE"));
        assertThat(db.pool("2027-01-15", "MAT", "MALE")).isEqualTo(male); // rolled back
        assertThat(db.count("SELECT COUNT(*) FROM booking_modification")).isZero();

        // Only confirmed bookings can be changed.
        String unpaid = createBooking("9876500003", participant("Raja", 30, "MALE", null, null, "[]")).split("\\|")[0];
        send(post(BOOKINGS + unpaid + "/changes/preview"), edit(0, "x",
                participantEdit(participantId("Raja"), "Raja K", 30, "MALE", null, null, "[]")))
                .andExpect(status().isConflict()).andExpect(jsonPath("$.error.code").value("INVALID_STATE_TRANSITION"));
    }

    @Test
    void cancellationsReleasePlacesAndDifferencesAreSettledManually() throws Exception {
        String ref = paidBooking("9876500004", participant("Arul", 45, "MALE", "MAT", "MALE", BOTH_NIGHTS),
                participant("Priya", 40, "FEMALE", "MAT", "FEMALE", BOTH_NIGHTS),
                participant("Joel", 10, "MALE", null, null, "[]"));
        long arul = participantId("Arul");
        long before = payable(ref);
        int[] maleBefore = db.pool("2027-01-16", "MAT", "MALE");

        // Cancel one participant: preview, then apply.
        String cancelArul = "{\"version\":" + version(ref) + ",\"reason\":\"Cannot come\",\"participantIds\":[" + arul + "]}";
        JsonNode preview = data(send(post(BOOKINGS + ref + "/cancel/preview"), cancelArul).andExpect(status().isOk()));
        assertThat(preview.path("difference").asLong()).isNegative();
        assertThat(preview.path("changes").toString()).contains("Cancel Arul");
        JsonNode result = data(send(post(BOOKINGS + ref + "/cancel"), cancelArul).andExpect(status().isOk()));
        assertThat(result.path("settlement").asString()).isEqualTo("PENDING_REFUND");
        long afterOne = payable(ref);
        assertThat(afterOne).isEqualTo(preview.path("revisedPayable").asLong()).isLessThan(before);
        assertThat(db.string("SELECT participant_status FROM participant WHERE id = ?", arul)).isEqualTo("CANCELLED");
        assertThat(db.pool("2027-01-16", "MAT", "MALE")[2]).isEqualTo(maleBefore[2] + 1);
        assertThat(db.string("SELECT booking_status FROM booking WHERE public_reference = ?", ref)).isEqualTo("CONFIRMED");
        long modId = result.path("modificationId").asLong();
        long refundDue = before - afterOne;

        // Refund recorded in two parts: amount capped at what is outstanding; settles once processed in full.
        send(post(BOOKINGS + ref + "/refunds"), refundBody(modId, refundDue + 1, "PENDING"))
                .andExpect(status().isBadRequest());
        long refundId = data(send(post(BOOKINGS + ref + "/refunds"), refundBody(modId, refundDue - 100, "PENDING"))
                .andExpect(status().isOk())).path("id").asLong();
        assertThat(outstanding(ref, modId)).isEqualTo(100);
        send(post(BOOKINGS + ref + "/refunds"), refundBody(modId, 100, "PROCESSED")).andExpect(status().isOk());
        assertThat(modStatus(modId)).isEqualTo("PENDING_REFUND"); // first part still pending
        int refundVersion = db.count("SELECT version FROM refund_record WHERE id = ?", refundId);
        send(post("/api/v1/admin/refunds/" + refundId + "/mark-processed"), "{\"version\":" + refundVersion
                + ",\"processedAt\":\"2026-12-22T10:00:00\",\"reason\":\"Paid by UPI\"}").andExpect(status().isOk());
        assertThat(modStatus(modId)).isEqualTo("SETTLED");
        assertThat(db.count("SELECT COUNT(*) FROM audit_log a JOIN booking b ON b.id = a.booking_id "
                + "WHERE b.public_reference = ? AND a.action = 'REFUND_RECORDED'", ref)).isEqualTo(2);

        // Cancel the whole booking; the remaining difference is waived.
        String cancelAll = "{\"version\":" + version(ref) + ",\"reason\":\"Family withdrew\",\"participantIds\":[]}";
        JsonNode all = data(send(post(BOOKINGS + ref + "/cancel"), cancelAll).andExpect(status().isOk()));
        assertThat(payable(ref)).isZero();
        assertThat(db.string("SELECT booking_status FROM booking WHERE public_reference = ?", ref)).isEqualTo("CANCELLED");
        assertThat(db.count("SELECT COUNT(*) FROM participant WHERE participant_status = 'ACTIVE'")).isZero();
        assertThat(db.count("SELECT COUNT(*) FROM participant_accommodation_night WHERE status <> 'CANCELLED'")).isZero();
        assertThat(db.count("SELECT COUNT(*) FROM v_inventory_reconciliation WHERE NOT is_consistent")).isZero();
        assertThat(emails(ref)).contains("BOOKING_CANCELLED:PENDING");
        long bookingId = bookingId(ref);
        String key = db.string("SELECT dedupe_key FROM email_outbox WHERE booking_id = ? AND template_code = 'BOOKING_CANCELLED'", bookingId);
        assertThat(renderer.render(EmailOutbox.Template.BOOKING_CANCELLED, bookingId, key).orElseThrow().text())
                .contains("has been cancelled by the organisers").contains("organisers will contact you");

        // A cancelled booking cannot be changed again.
        send(post(BOOKINGS + ref + "/cancel"), "{\"version\":" + version(ref) + ",\"reason\":\"again\",\"participantIds\":[]}")
                .andExpect(status().isConflict());

        long lastMod = all.path("modificationId").asLong();
        int modVersion = db.count("SELECT version FROM booking_modification WHERE id = ?", lastMod);
        send(post(BOOKINGS + "modifications/" + lastMod + "/waive"), "{\"version\":" + modVersion + ",\"reason\":\"\"}")
                .andExpect(status().isBadRequest());
        JsonNode waived = data(send(post(BOOKINGS + "modifications/" + lastMod + "/waive"),
                "{\"version\":" + modVersion + ",\"reason\":\"Donated to the camp\"}").andExpect(status().isOk()));
        assertThat(waived.path("settlementStatus").asString()).isEqualTo("WAIVED");
        assertThat(waived.path("outstanding").asLong()).isZero();
        send(post(BOOKINGS + "modifications/" + lastMod + "/waive"),
                "{\"version\":" + (modVersion + 1) + ",\"reason\":\"again\"}").andExpect(status().isConflict());
    }

    @Test
    void extraChargeIsSettledByALinkedManualCollection() throws Exception {
        String ref = paidBooking("9876500005", participant("Babu", 50, "MALE", null, null, "[]"));
        long babu = participantId("Babu");
        long before = payable(ref);
        JsonNode result = data(send(patch(BOOKINGS + ref), edit(version(ref), "Wife joins",
                participantEdit(babu, "Babu", 50, "MALE", null, null, "[]"),
                participantEdit(null, "Banu", 48, "FEMALE", null, null, "[]"))).andExpect(status().isOk()));
        long due = payable(ref) - before;
        assertThat(due).isPositive();
        assertThat(result.path("settlement").asString()).isEqualTo("PENDING_COLLECTION");
        long modId = result.path("modificationId").asLong();

        String collection = "{\"amountPaise\":%d,\"method\":\"CASH\",\"receivedAt\":\"2026-12-22T10:00:00\",\"note\":\"At office\","
                + "\"modificationId\":" + modId + "}";
        send(post(BOOKINGS + ref + "/manual-collections"), collection.formatted(due + 1)).andExpect(status().isBadRequest());
        send(post(BOOKINGS + ref + "/manual-collections"), collection.formatted(due)).andExpect(status().is2xxSuccessful());
        assertThat(modStatus(modId)).isEqualTo("SETTLED");
        assertThat(getData(BOOKINGS + ref).path("financials").path("balance").asLong()).isZero();
    }

    // ------------------------------------------------------------------ helpers

    long room(long floor, String code, String policy, int capacity, int beds, int mats) throws Exception {
        return data(send(post("/api/v1/admin/floors/" + floor + "/rooms"), "{\"roomCode\":\"" + code + "\",\"genderPolicy\":\""
                + policy + "\",\"physicalCapacity\":" + capacity + ",\"bedStock\":" + beds + ",\"matStock\":" + mats + "}"))
                .path("id").asLong();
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

    static String participant(String name, int age, String gender, String type, String dorm, String nights) {
        return "{\"fullName\":\"" + name + "\",\"age\":" + age + ",\"gender\":\"" + gender + "\",\"churchName\":\"MGH\","
                + "\"place\":\"Madurai\",\"attendanceDates\":" + ALL_DATES
                + (type == null ? "" : ",\"accommodationType\":\"" + type + "\",\"accommodationNights\":" + nights)
                + (dorm == null ? "" : ",\"matDormitory\":\"" + dorm + "\"") + "}";
    }

    static String participantEdit(Long id, String name, int age, String gender, String type, String dorm, String nights) {
        return "{" + (id == null ? "" : "\"participantId\":" + id + ",") + participant(name, age, gender, type, dorm, nights).substring(1);
    }

    static String edit(int version, String reason, String... participants) {
        return "{\"version\":" + version + ",\"reason\":\"" + reason + "\",\"participants\":[" + String.join(",", participants) + "]}";
    }

    static String refundBody(long modId, long amount, String status) {
        return "{\"modificationId\":" + modId + ",\"reason\":\"Change refund\",\"refund\":{\"amountPaise\":" + amount
                + ",\"method\":\"UPI\",\"status\":\"" + status + "\""
                + ("PROCESSED".equals(status) ? ",\"processedAt\":\"2026-12-22T09:00:00\"" : "") + "}}";
    }

    String createBooking(String mobile, String... participants) throws Exception {
        String body = "{\"primaryMobile\":\"" + mobile + "\",\"confirmMobile\":\"" + mobile + "\",\"email\":\"f@example.com\","
                + "\"preferredLanguage\":\"en\",\"termsAccepted\":true,\"participants\":[" + String.join(",", participants) + "]}";
        JsonNode d = json.readTree(mvc.perform(post("/api/v1/public/bookings").contentType(MediaType.APPLICATION_JSON)
                .content(body).header("Idempotency-Key", UUID.randomUUID().toString())).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("data");
        return d.path("bookingReference").asString() + "|" + d.path("razorpay").path("orderId").asString();
    }

    String paidBooking(String mobile, String... participants) throws Exception {
        String[] created = createBooking(mobile, participants).split("\\|");
        String ref = created[0];
        String orderId = created[1];
        String paymentId = "pay_" + ref.substring(5);
        long amount = payable(ref);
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

    long payable(String ref) {
        return jdbcTemplate.queryForObject("SELECT payable_total_paise FROM booking WHERE public_reference = ?", Long.class, ref.split("\\|")[0]);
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

    long nightId(String name, String night) {
        return jdbcTemplate.queryForObject("""
                SELECT n.id FROM participant_accommodation_night n JOIN participant p ON p.id = n.participant_id
                 WHERE p.full_name = ? AND n.night_date = ? AND n.status <> 'CANCELLED'""", Long.class, name, night);
    }

    String modStatus(long id) {
        return db.string("SELECT settlement_status FROM booking_modification WHERE id = ?", id);
    }

    long outstanding(String ref, long modId) throws Exception {
        for (JsonNode m : getData(BOOKINGS + ref).path("modifications")) {
            if (m.path("id").asLong() == modId) {
                return m.path("outstanding").asLong();
            }
        }
        throw new AssertionError("modification not found");
    }

    List<String> emails(String ref) {
        return jdbcTemplate.queryForList("""
                SELECT CONCAT(template_code, ':', status) FROM email_outbox o JOIN booking b ON b.id = o.booking_id
                 WHERE b.public_reference = ? ORDER BY o.id""", String.class, ref);
    }
}
