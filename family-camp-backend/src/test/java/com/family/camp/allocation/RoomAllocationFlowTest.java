package com.family.camp.allocation;

import static com.family.camp.support.AdminTestSupport.as;
import static com.family.camp.support.AdminTestSupport.xsrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.HexFormat;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import jakarta.mail.Session;
import jakarta.mail.internet.MimeMessage;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.mockito.ArgumentCaptor;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.transaction.support.TransactionTemplate;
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
import com.family.camp.config.AppProperties;
import com.family.camp.notification.EmailDispatcher;
import com.family.camp.notification.EmailRenderer;
import com.family.camp.payment.RazorpayGateway;
import com.family.camp.payment.RazorpayGateway.ProviderPayment;
import com.family.camp.support.AdminTestSupport;
import com.family.camp.support.BookingDbSupport;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Manual room allocation over committed data (docs/07 §7, docs/17 §7.8): A5 policy, type stock, physical
 * capacity, all-or-nothing multi-night assignment, reassignment, release, counters and public lookup.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIf("com.family.camp.FamilyCampBackendApplicationTests#databaseConfigured")
class RoomAllocationFlowTest {

    static final String KEY_SECRET = "test-key-secret";
    static final String ALL_DATES = "[\"2027-01-15\",\"2027-01-16\",\"2027-01-17\"]";
    static final String BOTH_NIGHTS = "[\"2027-01-15\",\"2027-01-16\"]";
    static final String BUILDING = "Alloc Test Block";
    static final String ALLOC = "/api/v1/admin/accommodation/allocations";

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbcTemplate;
    @Autowired RateLimiter rateLimiter;
    @Autowired AdminTestSupport admins;
    @Autowired ObjectMapper json;
    @Autowired EmailRenderer renderer;
    @Autowired AppProperties props;
    @Autowired TransactionTemplate tx;
    @Autowired Clock clock;
    @MockitoBean RazorpayGateway gateway;

    BookingDbSupport db;
    AdminUser admin;
    final AtomicInteger orderSeq = new AtomicInteger();
    long f1, f2, w1, m1;

    @BeforeEach
    void setUp() throws Exception {
        rateLimiter.clear();
        db = new BookingDbSupport(jdbcTemplate);
        db.openRegistration();
        admin = admins.createAdmin("alloc-" + UUID.randomUUID().toString().substring(0, 8));
        when(gateway.createOrder(anyLong(), anyString(), anyString(), any()))
                .thenAnswer(inv -> "order_A" + orderSeq.incrementAndGet());
        long building = data(send(post("/api/v1/admin/buildings"), "{\"name\":\"" + BUILDING + "\",\"sortOrder\":1}")).path("id").asLong();
        long floor = data(send(post("/api/v1/admin/buildings/" + building + "/floors"), "{\"name\":\"Ground\",\"sortOrder\":0}")).path("id").asLong();
        f1 = room(floor, "F1", "FAMILY", 2, 2, 0);
        f2 = room(floor, "F2", "FAMILY", 1, 1, 0);
        w1 = room(floor, "W1", "FEMALE", 1, 0, 1);
        m1 = room(floor, "M1", "MALE", 3, 0, 3);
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
                + "\"place\":\"Madurai\",\"attendanceDates\":" + ALL_DATES + ",\"accommodationType\":\"" + type
                + "\",\"accommodationNights\":" + nights + (dorm == null ? "" : ",\"matDormitory\":\"" + dorm + "\"") + "}";
    }

    /** Creates and pays a booking; returns its reference. */
    String paidBooking(String mobile, boolean pay, String... participants) throws Exception {
        String body = "{\"primaryMobile\":\"" + mobile + "\",\"confirmMobile\":\"" + mobile + "\",\"email\":\"f@example.com\","
                + "\"preferredLanguage\":\"en\",\"termsAccepted\":true,\"participants\":[" + String.join(",", participants) + "]}";
        JsonNode d = json.readTree(mvc.perform(post("/api/v1/public/bookings").contentType(MediaType.APPLICATION_JSON)
                .content(body).header("Idempotency-Key", UUID.randomUUID().toString())).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString()).path("data");
        String ref = d.path("bookingReference").asString();
        if (pay) {
            String orderId = d.path("razorpay").path("orderId").asString();
            String paymentId = "pay_" + ref.substring(5);
            long amount = jdbcTemplate.queryForObject("SELECT payable_total_paise FROM booking WHERE public_reference = ?", Long.class, ref);
            when(gateway.fetchPayment(paymentId)).thenReturn(new ProviderPayment(paymentId, orderId, "captured", amount, "INR", "upi", null, null));
            mvc.perform(post("/api/v1/public/payments/razorpay/verify").contentType(MediaType.APPLICATION_JSON)
                    .content("{\"bookingReference\":\"" + ref + "\",\"razorpayOrderId\":\"" + orderId + "\",\"razorpayPaymentId\":\""
                            + paymentId + "\",\"razorpaySignature\":\"" + hmac(orderId + "|" + paymentId) + "\"}"))
                    .andExpect(jsonPath("$.data.result").value("CONFIRMED"));
        }
        return ref;
    }

    static String hmac(String data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(KEY_SECRET.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
        return HexFormat.of().formatHex(mac.doFinal(data.getBytes(StandardCharsets.UTF_8)));
    }

    long nightId(String name, String night) {
        return jdbcTemplate.queryForObject("""
                SELECT n.id FROM participant_accommodation_night n JOIN participant p ON p.id = n.participant_id
                 WHERE p.full_name = ? AND n.night_date = ? AND n.status <> 'CANCELLED'""", Long.class, name, night);
    }

    long activeAllocation(String name, String night) {
        return jdbcTemplate.queryForObject("SELECT id FROM room_allocation WHERE active_accommodation_night_id = ?",
                Long.class, nightId(name, night));
    }

    int allocationVersion(long id) {
        return jdbcTemplate.queryForObject("SELECT version FROM room_allocation WHERE id = ?", Integer.class, id);
    }

    ResultActions allocate(long roomId, long... nights) throws Exception {
        StringBuilder ids = new StringBuilder();
        for (long n : nights) {
            ids.append(ids.isEmpty() ? "" : ",").append(n);
        }
        return send(post(ALLOC), "{\"accommodationNightIds\":[" + ids + "],\"roomId\":" + roomId + ",\"note\":\"Initial\"}");
    }

    int consistencyIssues() {
        return db.count("SELECT COUNT(*) FROM v_inventory_reconciliation WHERE NOT is_consistent")
                + db.count("SELECT COUNT(*) FROM v_integrity_exceptions");
    }

    List<String> emails(String ref) {
        return jdbcTemplate.queryForList("""
                SELECT CONCAT(template_code, ':', status) FROM email_outbox o JOIN booking b ON b.id = o.booking_id
                 WHERE b.public_reference = ? ORDER BY o.id""", String.class, ref);
    }

    /** A sender wired like production but with a mocked SMTP client (the test profile never sends). */
    EmailDispatcher dispatcher(JavaMailSender sender) {
        AppProperties p = new AppProperties(props.businessZone(), props.cors(), props.security(), props.bootstrapAdmin(),
                props.booking(), props.rateLimit(), props.razorpay(),
                new AppProperties.Mail(true, "camp@example.test", "MGH Family Camp"));
        return new EmailDispatcher(jdbcTemplate, tx,
                new StaticListableBeanFactory(Map.of("mailSender", sender)).getBeanProvider(JavaMailSender.class),
                renderer, p, "test-password", clock);
    }

    static String raw(MimeMessage m) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        m.writeTo(out);
        return out.toString(StandardCharsets.UTF_8);
    }

    // ------------------------------------------------------------------ tests

    @Test
    void eachRoomChangeQueuesAnEmailAndTheOutboxSendsRetriesAndGivesUp() throws Exception {
        String ref = paidBooking("9876543219", true, participant("Mum Bed", 35, "FEMALE", "BED", null, BOTH_NIGHTS));
        assertThat(emails(ref)).containsExactly("BOOKING_CONFIRMATION:PENDING", "PAYMENT_RECEIPT:PENDING");

        allocate(f1, nightId("Mum Bed", "2027-01-15")).andExpect(status().isOk());
        allocate(f2, nightId("Mum Bed", "2027-01-16")).andExpect(status().isOk()); // covered by the unsent email
        assertThat(emails(ref)).containsExactly("BOOKING_CONFIRMATION:PENDING", "PAYMENT_RECEIPT:PENDING",
                "ROOM_ALLOCATION:PENDING");

        JavaMailSender sender = mock(JavaMailSender.class);
        when(sender.createMimeMessage()).thenAnswer(i -> new MimeMessage(Session.getInstance(new Properties())));
        EmailDispatcher dispatcher = dispatcher(sender);
        assertThat(dispatcher.ready()).isTrue();
        assertThat(dispatcher.dispatchDue()).isEqualTo(3);
        ArgumentCaptor<MimeMessage> sent = ArgumentCaptor.forClass(MimeMessage.class);
        verify(sender, times(3)).send(sent.capture());
        Map<String, MimeMessage> bySubject = new java.util.HashMap<>();
        for (MimeMessage m : sent.getAllValues()) {
            bySubject.put(m.getSubject().substring(0, m.getSubject().indexOf(':')), m);
            assertThat(m.getAllRecipients()[0].toString()).isEqualTo("f@example.com");
        }
        assertThat(bySubject).containsOnlyKeys("Booking confirmed", "Payment receipt", "Room details updated");
        assertThat(raw(bySubject.get("Room details updated"))).contains("Night of 15 Jan", "room F1", "room F2");
        assertThat(raw(bySubject.get("Payment receipt"))).contains("pay_" + ref.substring(5));
        assertThat(emails(ref)).containsOnly("BOOKING_CONFIRMATION:SENT", "PAYMENT_RECEIPT:SENT", "ROOM_ALLOCATION:SENT");
        assertThat(dispatcher.dispatchDue()).isZero(); // nothing sent twice

        // A change after the email went out queues a new one (D7: on each change).
        long a15 = activeAllocation("Mum Bed", "2027-01-15");
        send(delete(ALLOC + "/" + a15), "{\"version\":" + allocationVersion(a15) + ",\"reason\":\"Moved out\"}")
                .andExpect(status().isOk());
        assertThat(emails(ref)).last().isEqualTo("ROOM_ALLOCATION:PENDING");

        // The mail server refuses: retried later, then given up; booking and allocation are untouched.
        doThrow(new MailSendException("down")).when(sender).send(org.mockito.ArgumentMatchers.any(MimeMessage.class));
        assertThat(dispatcher.dispatchDue()).isEqualTo(1);
        long emailId = jdbcTemplate.queryForObject("SELECT MAX(id) FROM email_outbox", Long.class);
        Map<String, Object> row = jdbcTemplate.queryForMap("SELECT status, attempt_count, last_error FROM email_outbox WHERE id = ?", emailId);
        assertThat(row.get("status")).isEqualTo("FAILED");
        assertThat(((Number) row.get("attempt_count")).intValue()).isEqualTo(1);
        assertThat(dispatcher.dispatchDue()).isZero(); // back-off: not due yet
        jdbcTemplate.update("UPDATE email_outbox SET attempt_count = max_attempts - 1, next_attempt_at = ? WHERE id = ?",
                Timestamp.from(clock.instant().minusSeconds(60)), emailId);
        assertThat(dispatcher.dispatchDue()).isEqualTo(1);
        assertThat(emails(ref)).last().isEqualTo("ROOM_ALLOCATION:DEAD");
        assertThat(jdbcTemplate.queryForObject("SELECT booking_status FROM booking WHERE public_reference = ?", String.class, ref))
                .isEqualTo("CONFIRMED");

        // An admin can see the failure and retry it.
        JsonNode detail = getData("/api/v1/admin/bookings/" + ref);
        JsonNode dead = detail.path("emails").get(3);
        assertThat(dead.path("status").asString()).isEqualTo("DEAD");
        assertThat(dead.path("lastError").asString()).contains("mail server");
        send(post("/api/v1/admin/bookings/" + ref + "/emails/" + emailId + "/retry"), "").andExpect(status().isOk());
        assertThat(emails(ref)).last().isEqualTo("ROOM_ALLOCATION:PENDING");
        assertThat(db.count("SELECT COUNT(*) FROM audit_log WHERE action = 'EMAIL_RETRIED' AND admin_user_id = ?", admin.getId())).isEqualTo(1);
        send(post("/api/v1/admin/bookings/" + ref + "/emails/" + emailId + "/retry"), "").andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("INVALID_STATE_TRANSITION"));
    }

    @Test
    void queueRoomsAndSameRoomBothNightsAreAllocatedAllOrNothing() throws Exception {
        paidBooking("9876543210", true, participant("Adult Bed", 30, "MALE", "BED", null, BOTH_NIGHTS),
                participant("Child Mat", 8, "MALE", "MAT", "FEMALE", "[\"2027-01-15\"]"));

        JsonNode queue = getData("/api/v1/admin/accommodation/unallocated");
        assertThat(queue.path("counts").path("waiting").asInt()).isEqualTo(3);
        assertThat(queue.path("items")).hasSize(2);
        JsonNode adult = queue.path("items").get(0);
        assertThat(adult.path("fullName").asString()).isEqualTo("Adult Bed");
        assertThat(adult.path("nights")).hasSize(2);
        assertThat(adult.path("nights").get(0).path("roomId").isNull()).isTrue();
        assertThat(getData("/api/v1/admin/accommodation/unallocated?pool=FEMALE").path("items")).hasSize(1);

        JsonNode rooms = getData("/api/v1/admin/accommodation/rooms?pool=FAMILY");
        assertThat(rooms).hasSize(2);
        assertThat(rooms.get(0).path("label").asString()).isEqualTo(BUILDING + " / Ground / F1");
        assertThat(rooms.get(0).path("nights").get(0).path("remaining").asInt()).isEqualTo(2);

        allocate(f1, nightId("Adult Bed", "2027-01-15"), nightId("Adult Bed", "2027-01-16")).andExpect(status().isOk())
                .andExpect(jsonPath("$.data.length()").value(2))
                .andExpect(jsonPath("$.data[0].roomLabel").value(BUILDING + " / Ground / F1"));
        assertThat(db.pool("2027-01-15", "BED", "FAMILY")).containsExactly(0, 0, 2);
        assertThat(db.count("SELECT allocated_quantity FROM inventory_pool WHERE night_date = '2027-01-16' AND accommodation_type = 'BED'")).isEqualTo(1);
        assertThat(getData("/api/v1/admin/accommodation/unallocated").path("items")).hasSize(1); // only the child waits
        assertThat(getData("/api/v1/admin/accommodation/unallocated?show=all").path("items")).hasSize(2);
        assertThat(db.count("SELECT COUNT(*) FROM audit_log WHERE action = 'ROOM_ALLOCATED' AND admin_user_id = ?", admin.getId())).isEqualTo(2);

        // A second time is a conflict (one active room per participant-night).
        allocate(f2, nightId("Adult Bed", "2027-01-15")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.code").value("ROOM_ALLOCATION_CONFLICT"));

        // A5: the child booked a women's-dorm mat; men's dorm and family rooms are refused.
        allocate(m1, nightId("Child Mat", "2027-01-15")).andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.message").value(org.hamcrest.Matchers.containsString("women's dormitory")));
        allocate(f2, nightId("Child Mat", "2027-01-15")).andExpect(status().isConflict());
        allocate(w1, nightId("Child Mat", "2027-01-15")).andExpect(status().isOk());

        JsonNode occ = getData("/api/v1/admin/rooms/" + f1 + "/allocations");
        assertThat(occ.path("nights").get(0).path("occupants").get(0).path("fullName").asString()).isEqualTo("Adult Bed");
        assertThat(occ.path("nights").get(1).path("occupants")).hasSize(1);
        assertThat(consistencyIssues()).isZero();

        // Public lookup now shows the room (A11).
        mvc.perform(post("/api/v1/public/bookings/lookup").contentType(MediaType.APPLICATION_JSON).content("{\"mobile\":\"9876543210\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.bookings[0].participants[0].accommodation[0].room").value("F1"))
                .andExpect(jsonPath("$.data.bookings[0].participants[0].accommodation[0].allocationStatus").value("ALLOCATED"));
    }

    @Test
    void stockAndCapacityAreCheckedPerNightAndAFailedRequestChangesNothing() throws Exception {
        paidBooking("9876543210", true, participant("Bed One", 40, "MALE", "BED", null, BOTH_NIGHTS),
                participant("Bed Two", 38, "FEMALE", "BED", null, BOTH_NIGHTS));
        // F2 has one bed: two people on one night do not fit, and neither is placed.
        allocate(f2, nightId("Bed One", "2027-01-15"), nightId("Bed Two", "2027-01-15"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error.message").value(org.hamcrest.Matchers.containsString("1 bed place(s) left")));
        assertThat(db.count("SELECT COUNT(*) FROM room_allocation")).isZero();
        assertThat(db.pool("2027-01-15", "BED", "FAMILY")).containsExactly(0, 2, 1);

        // Different rooms per night (D11): night 1 in F2, night 2 in F1.
        allocate(f2, nightId("Bed One", "2027-01-15")).andExpect(status().isOk());
        allocate(f1, nightId("Bed One", "2027-01-16")).andExpect(status().isOk());
        allocate(f2, nightId("Bed Two", "2027-01-15")).andExpect(status().isConflict()); // F2 full that night
        allocate(f2, nightId("Bed Two", "2027-01-16")).andExpect(status().isOk());      // but free the next
        assertThat(consistencyIssues()).isZero();

        // An unpaid checkout cannot be allocated.
        paidBooking("9123456780", false, participant("Unpaid Mat", 30, "MALE", "MAT", "MALE", "[\"2027-01-15\"]"));
        allocate(m1, nightId("Unpaid Mat", "2027-01-15")).andExpect(status().isConflict());
    }

    @Test
    void reassignmentMovesAtomicallyAndReleaseReturnsThePlaceToTheQueue() throws Exception {
        paidBooking("9876543210", true, participant("Adult Bed", 30, "MALE", "BED", null, BOTH_NIGHTS));
        allocate(f1, nightId("Adult Bed", "2027-01-15"), nightId("Adult Bed", "2027-01-16")).andExpect(status().isOk());
        long a16 = activeAllocation("Adult Bed", "2027-01-16");

        send(patch(ALLOC + "/" + a16), "{\"roomId\":" + f2 + ",\"version\":99,\"reason\":\"Move\"}")
                .andExpect(jsonPath("$.error.code").value("CONCURRENT_MODIFICATION"));
        send(patch(ALLOC + "/" + a16), "{\"roomId\":" + w1 + ",\"version\":" + allocationVersion(a16) + ",\"reason\":\"Move\"}")
                .andExpect(status().isConflict()); // wrong pool
        send(patch(ALLOC + "/" + a16), "{\"roomId\":" + f2 + ",\"version\":" + allocationVersion(a16) + ",\"reason\":\"\"}")
                .andExpect(status().isBadRequest()); // reason mandatory
        send(patch(ALLOC + "/" + a16), "{\"roomId\":" + f2 + ",\"version\":" + allocationVersion(a16) + ",\"reason\":\"Quieter room\"}")
                .andExpect(status().isOk()).andExpect(jsonPath("$.data.roomLabel").value(BUILDING + " / Ground / F2"));
        long moved = activeAllocation("Adult Bed", "2027-01-16");
        assertThat(db.string("SELECT CONCAT(status, '/', replaced_by_allocation_id) FROM room_allocation WHERE id = ?", a16))
                .isEqualTo("RELEASED/" + moved);
        assertThat(db.count("SELECT allocated_quantity FROM inventory_pool WHERE night_date = '2027-01-16' AND accommodation_type = 'BED'")).isEqualTo(1);
        assertThat(db.count("SELECT COUNT(*) FROM audit_log WHERE action = 'ROOM_REALLOCATED' AND reason = 'Quieter room'")).isEqualTo(1);

        long a15 = activeAllocation("Adult Bed", "2027-01-15");
        send(delete(ALLOC + "/" + a15), "{\"version\":" + allocationVersion(a15) + ",\"reason\":\"Family asked to wait\"}")
                .andExpect(status().isOk());
        assertThat(db.pool("2027-01-15", "BED", "FAMILY")).containsExactly(0, 1, 2);
        assertThat(getData("/api/v1/admin/accommodation/unallocated").path("items").get(0).path("nights").get(0).path("roomId").isNull()).isTrue();
        send(delete(ALLOC + "/" + a15), "{\"version\":" + allocationVersion(a15) + ",\"reason\":\"again\"}").andExpect(status().isConflict());
        assertThat(consistencyIssues()).isZero();

        // A room with an active allocation cannot be deactivated (existing room rule).
        int v = jdbcTemplate.queryForObject("SELECT version FROM room WHERE id = ?", Integer.class, f2);
        send(patch("/api/v1/admin/rooms/" + f2), "{\"roomCode\":\"F2\",\"genderPolicy\":\"FAMILY\",\"physicalCapacity\":1,\"bedStock\":1,"
                + "\"matStock\":0,\"active\":false,\"reason\":\"closing\",\"version\":" + v + "}")
                .andExpect(jsonPath("$.error.code").value("ROOM_HAS_ALLOCATIONS"));
    }

    @Test
    void allocationNeedsAnAdminSessionAndCsrf() throws Exception {
        mvc.perform(get("/api/v1/admin/accommodation/unallocated")).andExpect(status().isUnauthorized());
        mvc.perform(post(ALLOC).with(as(admin)).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isForbidden());
    }
}
