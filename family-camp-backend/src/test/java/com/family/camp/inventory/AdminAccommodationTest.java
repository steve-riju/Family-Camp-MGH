package com.family.camp.inventory;

import static com.family.camp.support.AdminTestSupport.as;
import static com.family.camp.support.AdminTestSupport.xsrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.annotation.Transactional;

import com.family.camp.admin.AdminUser;
import com.family.camp.audit.AuditAction;
import com.family.camp.audit.AuditLog;
import com.family.camp.audit.AuditLogRepository;
import com.family.camp.support.AdminTestSupport;

import jakarta.persistence.EntityManager;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@EnabledIf("com.family.camp.FamilyCampBackendApplicationTests#databaseConfigured")
class AdminAccommodationTest {

    static final LocalDate NIGHT1 = LocalDate.of(2027, 1, 15);
    static final LocalDate NIGHT2 = LocalDate.of(2027, 1, 16);
    static final PoolKey BED_FAMILY = new PoolKey(AccommodationType.BED, AccommodationPool.FAMILY);
    static final PoolKey MAT_MALE = new PoolKey(AccommodationType.MAT, AccommodationPool.MALE);
    static final PoolKey MAT_FEMALE = new PoolKey(AccommodationType.MAT, AccommodationPool.FEMALE);

    @Autowired MockMvc mvc;
    @Autowired AdminTestSupport admins;
    @Autowired InventoryPoolRepository pools;
    @Autowired AuditLogRepository auditLogs;
    @Autowired EntityManager em;
    @Autowired ObjectMapper json;

    AdminUser admin;
    Map<String, Integer> baseline;

    @BeforeEach
    void setUp() {
        admin = admins.createAdmin("inventory_admin");
        baseline = totals();
    }

    // ------------------------------------------------------------------ helpers

    private ResultActions send(MockHttpServletRequestBuilder req, String body) throws Exception {
        return mvc.perform(req.with(as(admin)).with(xsrf()).contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private JsonNode data(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString()).get("data");
    }

    private Map<String, Integer> totals() {
        em.flush();
        em.clear();
        Map<String, Integer> m = new HashMap<>();
        pools.findAll().forEach(p -> m.put(key(p.getNightDate(), new PoolKey(p.getAccommodationType(), p.getPoolCode())), p.getTotalQuantity()));
        return m;
    }

    private static String key(LocalDate night, PoolKey k) {
        return night + "/" + k.type() + "/" + k.pool();
    }

    /** Change in pool total since the test started, asserting both nights moved identically (D4). */
    private int growth(PoolKey k) {
        Map<String, Integer> now = totals();
        int n1 = now.get(key(NIGHT1, k)) - baseline.get(key(NIGHT1, k));
        int n2 = now.get(key(NIGHT2, k)) - baseline.get(key(NIGHT2, k));
        assertThat(n1).as("both nights change identically for " + k).isEqualTo(n2);
        return n1;
    }

    private long createFloor() throws Exception {
        long buildingId = data(send(post("/api/v1/admin/buildings"), "{\"name\":\"Test Block\",\"sortOrder\":1}")
                .andExpect(status().isCreated())).get("id").asLong();
        return data(send(post("/api/v1/admin/buildings/" + buildingId + "/floors"), "{\"name\":\"Ground\",\"sortOrder\":0}")
                .andExpect(status().isCreated())).get("id").asLong();
    }

    private JsonNode createRoom(long floorId, String code, String policy, int capacity, int beds, int mats) throws Exception {
        return data(send(post("/api/v1/admin/floors/" + floorId + "/rooms"), roomJson(code, policy, capacity, beds, mats))
                .andExpect(status().isCreated()));
    }

    private static String roomJson(String code, String policy, int capacity, int beds, int mats) {
        return "{\"roomCode\":\"" + code + "\",\"genderPolicy\":\"" + policy + "\",\"physicalCapacity\":" + capacity
                + ",\"bedStock\":" + beds + ",\"matStock\":" + mats + "}";
    }

    private static String roomUpdate(JsonNode room, String policy, int capacity, int beds, int mats, boolean active, String reason) {
        return "{\"roomCode\":\"" + room.get("roomCode").asText() + "\",\"genderPolicy\":\"" + policy + "\",\"physicalCapacity\":" + capacity
                + ",\"bedStock\":" + beds + ",\"matStock\":" + mats + ",\"active\":" + active
                + (reason == null ? "" : ",\"reason\":\"" + reason + "\"") + ",\"version\":" + room.get("version").asInt() + "}";
    }

    private JsonNode reloadRoom(long id) throws Exception {
        return data(mvc.perform(get("/api/v1/admin/rooms/" + id).with(as(admin))).andExpect(status().isOk()));
    }

    // ------------------------------------------------------------------ tests

    @Test
    void requiresAdmin() throws Exception {
        mvc.perform(get("/api/v1/admin/buildings")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/admin/inventory/summary")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/admin/buildings").with(xsrf()).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"X\"}"))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void hierarchyIsCreatedListedAndDuplicatesRejected() throws Exception {
        long floorId = createFloor();
        createRoom(floorId, "G-01", "MALE", 12, 0, 10);

        send(post("/api/v1/admin/buildings"), "{\"name\":\"test block\"}")
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors.name").exists());
        send(post("/api/v1/admin/floors/" + floorId + "/rooms"), roomJson("g-01", "FEMALE", 5, 0, 5))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors.roomCode").exists());

        mvc.perform(get("/api/v1/admin/buildings").with(as(admin)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data[?(@.name=='Test Block')].floors[0].name").value("Ground"))
            .andExpect(jsonPath("$.data[?(@.name=='Test Block')].floors[0].rooms[0].roomCode").value("G-01"))
            .andExpect(jsonPath("$.data[?(@.name=='Test Block')].floors[0].rooms[0].accommodationType").value("MAT"));
        mvc.perform(get("/api/v1/admin/floors/" + floorId + "/rooms").with(as(admin)))
            .andExpect(jsonPath("$.data.length()").value(1));

        assertThat(auditLogs.findByActionOrderByIdDesc(AuditAction.BUILDING_CREATED)).isNotEmpty();
        assertThat(auditLogs.findByActionOrderByIdDesc(AuditAction.FLOOR_CREATED)).isNotEmpty();
    }

    @Test
    void roomRulesFollowTheApprovedAccommodationModel() throws Exception {
        long floorId = createFloor();
        send(post("/api/v1/admin/floors/" + floorId + "/rooms"), roomJson("D1", "MALE", 10, 2, 5))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors.bedStock").exists());
        send(post("/api/v1/admin/floors/" + floorId + "/rooms"), roomJson("F1", "FAMILY", 10, 4, 2))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors.matStock").exists());
        send(post("/api/v1/admin/floors/" + floorId + "/rooms"), roomJson("D2", "FEMALE", 4, 0, 5))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors.physicalCapacity").exists());
        send(post("/api/v1/admin/floors/" + floorId + "/rooms"), "{\"roomCode\":\"D3\",\"genderPolicy\":\"MIXED\",\"physicalCapacity\":1,\"bedStock\":0,\"matStock\":0}")
            .andExpect(status().isBadRequest());
        assertThat(growth(MAT_MALE)).isZero();
        assertThat(growth(BED_FAMILY)).isZero();
    }

    @Test
    void roomStockFeedsEveryNightsPoolsAndSummaryReconciles() throws Exception {
        long floorId = createFloor();
        createRoom(floorId, "M1", "MALE", 12, 0, 10);
        createRoom(floorId, "W1", "FEMALE", 8, 0, 8);
        createRoom(floorId, "F1", "FAMILY", 6, 4, 0);
        createRoom(floorId, "F2", "FAMILY", 3, 2, 0);

        assertThat(growth(MAT_MALE)).isEqualTo(10);
        assertThat(growth(MAT_FEMALE)).isEqualTo(8);
        assertThat(growth(BED_FAMILY)).isEqualTo(6);

        JsonNode summary = data(mvc.perform(get("/api/v1/admin/inventory/summary").with(as(admin))).andExpect(status().isOk()));
        assertThat(summary.get("consistent").asBoolean()).isTrue();
        assertThat(summary.get("nights")).hasSize(2);
        for (JsonNode night : summary.get("nights")) {
            assertThat(night.get("pools")).hasSize(3);
            for (JsonNode p : night.get("pools")) {
                assertThat(p.get("total").asInt()).isEqualTo(p.get("configuredRoomStock").asInt());
                assertThat(p.get("available").asInt()).isEqualTo(p.get("total").asInt() - p.get("held").asInt()
                        - p.get("paidUnallocated").asInt() - p.get("allocated").asInt());
            }
        }

        AuditLog created = auditLogs.findByActionOrderByIdDesc(AuditAction.ROOM_CREATED).getFirst();
        assertThat(created.getAfterData()).contains("poolChanges").contains("2027-01-15").contains("2027-01-16");
    }

    @Test
    void stockChangesRequireReasonAdjustPoolsByDeltaAndAreAudited() throws Exception {
        long floorId = createFloor();
        JsonNode room = createRoom(floorId, "M1", "MALE", 12, 0, 10);

        send(patch("/api/v1/admin/rooms/" + room.get("id").asLong()), roomUpdate(room, "MALE", 12, 0, 12, true, null))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors.reason").exists());

        send(patch("/api/v1/admin/rooms/" + room.get("id").asLong()), roomUpdate(room, "MALE", 12, 0, 12, true, "Extra mats"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.matStock").value(12));
        assertThat(growth(MAT_MALE)).isEqualTo(12);

        // stale version
        send(patch("/api/v1/admin/rooms/" + room.get("id").asLong()), roomUpdate(room, "MALE", 12, 0, 3, true, "x"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("CONCURRENT_MODIFICATION"));

        room = reloadRoom(room.get("id").asLong());
        // policy change MALE -> FEMALE moves the places between pools
        send(patch("/api/v1/admin/rooms/" + room.get("id").asLong()), roomUpdate(room, "FEMALE", 12, 0, 7, true, "Re-designated"))
            .andExpect(status().isOk());
        assertThat(growth(MAT_MALE)).isZero();
        assertThat(growth(MAT_FEMALE)).isEqualTo(7);

        // notes-only change needs no reason and leaves pools alone
        room = reloadRoom(room.get("id").asLong());
        send(patch("/api/v1/admin/rooms/" + room.get("id").asLong()), roomUpdate(room, "FEMALE", 12, 0, 7, true, null).replace("}", ",\"notes\":\"near stairs\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.notes").value("near stairs"));
        assertThat(growth(MAT_FEMALE)).isEqualTo(7);

        AuditLog audit = auditLogs.findByActionOrderByIdDesc(AuditAction.ROOM_UPDATED).get(1);
        assertThat(audit.getReason()).isEqualTo("Re-designated");
        assertThat(audit.getBeforeData()).containsPattern("\"genderPolicy\":\\s*\"MALE\"");
        assertThat(audit.getAfterData()).containsPattern("\"genderPolicy\":\\s*\"FEMALE\"").contains("poolChanges");
    }

    @Test
    void stockCannotDropBelowHeldPaidOrAllocatedOnAnyNight() throws Exception {
        long floorId = createFloor();
        JsonNode room = createRoom(floorId, "M1", "MALE", 12, 0, 10);
        int night2Total = totals().get(key(NIGHT2, MAT_MALE));
        // simulate commitments on night 2 only: 4 held + 3 paid awaiting allocation
        em.createNativeQuery("UPDATE inventory_pool SET held_quantity = 4, paid_unallocated_quantity = 3"
                + " WHERE night_date = '2027-01-16' AND accommodation_type = 'MAT' AND pool_code = 'MALE'").executeUpdate();
        int committed = 7;
        int allowedReduction = night2Total - committed;

        send(patch("/api/v1/admin/rooms/" + room.get("id").asLong()), roomUpdate(room, "MALE", 12, 0, 10 - allowedReduction - 1, true, "Shrink"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("INVENTORY_BELOW_COMMITMENTS"))
            .andExpect(jsonPath("$.error.message").value(containsString("16 Jan 2027 MAT/MALE")));
        assertThat(reloadRoom(room.get("id").asLong()).get("matStock").asInt()).isEqualTo(10);
        assertThat(growth(MAT_MALE)).isEqualTo(10);

        // deactivating would also remove 10 places from night 2
        if (allowedReduction < 10) {
            send(patch("/api/v1/admin/rooms/" + room.get("id").asLong()), roomUpdate(room, "MALE", 12, 0, 10, false, "Closed"))
                .andExpect(jsonPath("$.error.code").value("INVENTORY_BELOW_COMMITMENTS"));
        }

        // reducing exactly to the commitments is allowed; available becomes 0 on night 2
        send(patch("/api/v1/admin/rooms/" + room.get("id").asLong()), roomUpdate(room, "MALE", 12, 0, 10 - allowedReduction, true, "Shrink"))
            .andExpect(status().isOk());
        em.clear();
        InventoryPool p2 = pools.findAll().stream().filter(p -> p.getNightDate().equals(NIGHT2)
                && p.getAccommodationType() == AccommodationType.MAT && p.getPoolCode() == AccommodationPool.MALE).findFirst().orElseThrow();
        assertThat(p2.getTotalQuantity()).isEqualTo(committed);
        assertThat(p2.getAvailableQuantity()).isZero();
    }

    @Test
    void deactivationRulesKeepActiveRoomsUnderActiveParents() throws Exception {
        long floorId = createFloor();
        JsonNode room = createRoom(floorId, "W1", "FEMALE", 8, 0, 8);
        JsonNode floor = data(mvc.perform(get("/api/v1/admin/rooms/" + room.get("id").asLong()).with(as(admin))));
        String floorJson = "{\"name\":\"Ground\",\"sortOrder\":0,\"active\":false,\"version\":%d}";
        long buildingId = data(mvc.perform(get("/api/v1/admin/buildings").with(as(admin))))
                .valueStream().filter(b -> b.get("name").asText().equals("Test Block")).findFirst().orElseThrow().get("id").asLong();

        send(patch("/api/v1/admin/floors/" + floorId), floorJson.formatted(0))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("INVALID_STATE_TRANSITION"));
        send(patch("/api/v1/admin/buildings/" + buildingId), "{\"name\":\"Test Block\",\"sortOrder\":1,\"active\":false,\"version\":0}")
            .andExpect(jsonPath("$.error.code").value("INVALID_STATE_TRANSITION"));

        send(patch("/api/v1/admin/rooms/" + room.get("id").asLong()), roomUpdate(room, "FEMALE", 8, 0, 8, false, "Under repair"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.active").value(false));
        assertThat(growth(MAT_FEMALE)).isZero();

        send(patch("/api/v1/admin/floors/" + floorId), floorJson.formatted(0)).andExpect(status().isOk());
        send(post("/api/v1/admin/floors/" + floorId + "/rooms"), roomJson("W2", "FEMALE", 2, 0, 2))
            .andExpect(jsonPath("$.error.code").value("INVALID_STATE_TRANSITION"));
        room = reloadRoom(room.get("id").asLong());
        send(patch("/api/v1/admin/rooms/" + room.get("id").asLong()), roomUpdate(room, "FEMALE", 8, 0, 8, true, "Repaired"))
            .andExpect(jsonPath("$.error.code").value("INVALID_STATE_TRANSITION"));
        assertThat(growth(MAT_FEMALE)).isZero();
        assertThat(floor).isNotNull();
    }

    @Test
    void roomsWithActiveAllocationsCannotChangePolicyDeactivateOrDropBelowAllocated() throws Exception {
        long floorId = createFloor();
        JsonNode room = createRoom(floorId, "F1", "FAMILY", 6, 4, 0);
        long roomId = room.get("id").asLong();
        insertActiveBedAllocation(roomId);

        send(patch("/api/v1/admin/rooms/" + roomId), roomUpdate(room, "FEMALE", 6, 0, 4, true, "Convert"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("ROOM_HAS_ALLOCATIONS"));
        send(patch("/api/v1/admin/rooms/" + roomId), roomUpdate(room, "FAMILY", 6, 4, 0, false, "Close"))
            .andExpect(jsonPath("$.error.code").value("ROOM_HAS_ALLOCATIONS"));
        send(patch("/api/v1/admin/rooms/" + roomId), roomUpdate(room, "FAMILY", 6, 0, 0, true, "No beds"))
            .andExpect(jsonPath("$.error.code").value("ROOM_HAS_ALLOCATIONS"));

        send(patch("/api/v1/admin/rooms/" + roomId), roomUpdate(room, "FAMILY", 6, 1, 0, true, "Fewer beds"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.bedStock").value(1));
        assertThat(growth(BED_FAMILY)).isEqualTo(1);
    }

    @Test
    void inventoryStaysEditableAfterPricingLock() throws Exception {
        em.createNativeQuery("UPDATE pricing_version SET status = 'LOCKED', locked_at = UTC_TIMESTAMP(3) WHERE status = 'DRAFT'").executeUpdate();
        long floorId = createFloor();
        JsonNode room = createRoom(floorId, "M1", "MALE", 12, 0, 10);
        send(patch("/api/v1/admin/rooms/" + room.get("id").asLong()), roomUpdate(room, "MALE", 12, 0, 11, true, "More"))
            .andExpect(status().isOk());
        assertThat(growth(MAT_MALE)).isEqualTo(11);
    }

    /** Paid BED entitlement for 15 Jan with an ACTIVE allocation to the room (and the pool counter moved). */
    private void insertActiveBedAllocation(long roomId) {
        Long pricingId = ((Number) em.createNativeQuery("SELECT id FROM pricing_version ORDER BY id LIMIT 1").getSingleResult()).longValue();
        em.createNativeQuery("""
                INSERT INTO booking (public_reference, primary_mobile, pricing_version_id, registration_total_paise,
                  accommodation_gross_paise, accommodation_subsidy_paise, payable_total_paise, terms_version, terms_accepted_at)
                VALUES ('INVTEST01', '+919876543210', ?1, 20000, 0, 0, 20000, 't1', UTC_TIMESTAMP(3))""")
            .setParameter(1, pricingId).executeUpdate();
        Long bookingId = lastId();
        em.createNativeQuery("""
                INSERT INTO participant (booking_id, sort_order, full_name, entered_age, age_category, gender, church_name, place,
                  accommodation_type)
                VALUES (?1, 1, 'Inventory Test', 40, 'ADULT', 'MALE', 'Church', 'Place', 'BED')""")
            .setParameter(1, bookingId).executeUpdate();
        Long participantId = lastId();
        em.createNativeQuery("""
                INSERT INTO participant_accommodation_night (participant_id, night_date, accommodation_type, pool_code, status)
                VALUES (?1, '2027-01-15', 'BED', 'FAMILY', 'CONFIRMED')""")
            .setParameter(1, participantId).executeUpdate();
        Long nightId = lastId();
        em.createNativeQuery("""
                INSERT INTO room_allocation (accommodation_night_id, participant_id, night_date, accommodation_type, pool_code,
                  room_id, assigned_by)
                VALUES (?1, ?2, '2027-01-15', 'BED', 'FAMILY', ?3, ?4)""")
            .setParameter(1, nightId).setParameter(2, participantId).setParameter(3, roomId).setParameter(4, admin.getId())
            .executeUpdate();
        em.createNativeQuery("UPDATE inventory_pool SET allocated_quantity = allocated_quantity + 1"
                + " WHERE night_date = '2027-01-15' AND accommodation_type = 'BED' AND pool_code = 'FAMILY'").executeUpdate();
    }

    private Long lastId() {
        return ((Number) em.createNativeQuery("SELECT LAST_INSERT_ID()").getSingleResult()).longValue();
    }
}
