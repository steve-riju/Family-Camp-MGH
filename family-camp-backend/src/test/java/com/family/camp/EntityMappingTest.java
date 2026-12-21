package com.family.camp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.PersistenceException;
import jakarta.persistence.Table;

import org.hibernate.Hibernate;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import com.family.camp.admin.AdminUser;
import com.family.camp.audit.AuditLog;
import com.family.camp.booking.ParticipantAttendance;
import com.family.camp.inventory.AccommodationPool;
import com.family.camp.inventory.AccommodationType;
import com.family.camp.inventory.Building;
import com.family.camp.inventory.Floor;
import com.family.camp.inventory.InventoryPool;
import com.family.camp.inventory.Room;
import com.family.camp.pricing.PricingVersion;
import com.family.camp.settings.CampDate;
import com.family.camp.settings.CampNight;
import com.family.camp.settings.CampSettings;

/**
 * Entity mappings against the real MySQL test schema (family_camp_test). Hibernate's
 * ddl-auto=validate already checks every mapped column type at startup; these tests add
 * coverage (every table mapped once) and round-trips. Each test rolls back.
 */
@SpringBootTest
@ActiveProfiles("test")
@Transactional
@EnabledIf("com.family.camp.FamilyCampBackendApplicationTests#databaseConfigured")
class EntityMappingTest {

	@PersistenceContext
	private EntityManager em;

	@Autowired
	private JdbcTemplate jdbc;

	@Test
	void everyTableIsMappedByExactlyOneEntity() {
		List<String> mapped = em.getMetamodel().getEntities().stream()
				.map(e -> e.getJavaType().getAnnotation(Table.class).name())
				.toList();
		Set<String> tables = Set.copyOf(jdbc.queryForList("""
				SELECT TABLE_NAME FROM information_schema.TABLES
				 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_TYPE = 'BASE TABLE'
				   AND TABLE_NAME <> 'flyway_schema_history'""", String.class));

		assertThat(mapped).doesNotHaveDuplicates();
		assertThat(Set.copyOf(mapped)).isEqualTo(tables).hasSize(33);
	}

	@Test
	void seededReferenceDataReadsBackWithUtcInstants() {
		CampSettings settings = em.find(CampSettings.class, CampSettings.SINGLETON_ID);
		assertThat(settings.getRegistrationMode()).isEqualTo(CampSettings.RegistrationMode.SCHEDULED);
		// 26 Dec 2026 00:00 IST and 16 Jan 2027 00:00 IST (exclusive), stored as UTC.
		assertThat(settings.getRegistrationOpensAt()).isEqualTo(Instant.parse("2026-12-25T18:30:00Z"));
		assertThat(settings.getRegistrationClosesAt()).isEqualTo(Instant.parse("2027-01-15T18:30:00Z"));

		assertThat(em.createQuery("select d from CampDate d order by d.sortOrder", CampDate.class).getResultList())
				.extracting(CampDate::getCampDate)
				.containsExactly(LocalDate.of(2027, 1, 15), LocalDate.of(2027, 1, 16), LocalDate.of(2027, 1, 17));
		assertThat(em.createQuery("select n from CampNight n order by n.sortOrder", CampNight.class).getResultList())
				.extracting(CampNight::getNightDate)
				.containsExactly(LocalDate.of(2027, 1, 15), LocalDate.of(2027, 1, 16));

		PricingVersion pricing = em.createQuery("select p from PricingVersion p where p.versionLabel = '2027-v1'",
				PricingVersion.class).getSingleResult();
		assertThat(pricing.getStatus()).isEqualTo(PricingVersion.Status.DRAFT);
		assertThat(pricing.getChildMaxAge()).isEqualTo((byte) 12);
		assertThat(pricing.getBedGrossPerNightPaise()).isEqualTo(30000L);

		List<InventoryPool> pools = em.createQuery("select p from InventoryPool p", InventoryPool.class).getResultList();
		assertThat(pools).hasSize(6);
		Set<String> keys = pools.stream()
				.map(p -> p.getNightDate() + "/" + p.getAccommodationType() + "/" + p.getPoolCode())
				.collect(Collectors.toSet());
		assertThat(keys).containsExactlyInAnyOrder(
				"2027-01-15/MAT/MALE", "2027-01-15/MAT/FEMALE", "2027-01-15/BED/FAMILY",
				"2027-01-16/MAT/MALE", "2027-01-16/MAT/FEMALE", "2027-01-16/BED/FAMILY");
	}

	@Test
	void buildingFloorRoomRoundTripWithDatabaseGeneratedColumns() {
		Building building = new Building("Mapping Test Block", null, 1);
		Floor floor = new Floor(building, "Ground", 0);
		Room room = new Room(floor, "MT-1", AccommodationPool.FAMILY, 6, 4, 0, "family room");
		em.persist(building);
		em.persist(floor);
		em.persist(room);
		em.flush();

		assertThat(room.getId()).isNotNull();
		assertThat(room.getCreatedAt()).isNotNull();
		assertThat(room.getUpdatedAt()).isNotNull();
		assertThat(room.getVersion()).isZero();

		em.clear();
		Room loaded = em.find(Room.class, room.getId());
		assertThat(loaded.getGenderPolicy()).isEqualTo(AccommodationPool.FAMILY);
		assertThat(loaded.getBedStock()).isEqualTo(4);
		assertThat(Hibernate.isInitialized(loaded.getFloor())).as("floor is lazy").isFalse();
		assertThat(loaded.getFloor().getBuilding().getName()).isEqualTo("Mapping Test Block");
	}

	@Test
	void roomCheckConstraintsSurfaceAsErrors() {
		Building building = new Building("Constraint Test Block", null, 1);
		Floor floor = new Floor(building, "Ground", 0);
		em.persist(building);
		em.persist(floor);
		// IDENTITY ids: Hibernate inserts on persist(), so the CHECK fires there.
		assertThatThrownBy(() -> em.persist(new Room(floor, "M-BED", AccommodationPool.MALE, 4, 1, 2, null)))
				.isInstanceOf(PersistenceException.class)
				.hasStackTraceContaining("ck_room_beds_family_only");
	}

	@Test
	void inventoryPoolAvailableQuantityIsReadFromGeneratedColumn() {
		InventoryPool pool = em.createQuery("""
				select p from InventoryPool p where p.nightDate = :night and p.accommodationType = :type
				 and p.poolCode = :pool""", InventoryPool.class)
				.setParameter("night", LocalDate.of(2027, 1, 16))
				.setParameter("type", AccommodationType.MAT)
				.setParameter("pool", AccommodationPool.FEMALE)
				.getSingleResult();
		em.createNativeQuery("UPDATE inventory_pool SET total_quantity = 10, held_quantity = 3, "
				+ "paid_unallocated_quantity = 2, allocated_quantity = 1 WHERE id = ?1")
				.setParameter(1, pool.getId())
				.executeUpdate();
		em.refresh(pool);

		assertThat(pool.getTotalQuantity()).isEqualTo(10);
		assertThat(pool.getAvailableQuantity()).isEqualTo(4);
	}

	@Test
	void auditLogStoresJsonAndAdminUserDefaults() {
		AdminUser admin = new AdminUser("mapping_test_admin", "Mapping Test", "{bcrypt}not-a-real-hash",
				Instant.parse("2026-12-22T00:00:00Z"));
		em.persist(admin);
		AuditLog log = new AuditLog(AuditLog.ActorType.ADMIN, null, "ROOM_STOCK_CHANGED", "room", "1", null,
				"mapping test", "{\"bedStock\": 2}", "{\"bedStock\": 3}", "req_test");
		em.flush();
		assertThat(admin.getRole()).isEqualTo(AdminUser.Role.ADMIN);
		assertThat(admin.getStatus()).isEqualTo(AdminUser.Status.ACTIVE);
		assertThat(admin.getCreatedAt()).isNotNull();

		// ck_audit_admin_actor: an ADMIN actor needs admin_user_id.
		assertThatThrownBy(() -> em.persist(log)).hasStackTraceContaining("ck_audit_admin_actor");
	}

	@Test
	void auditLogJsonRoundTrip() {
		AuditLog log = new AuditLog(AuditLog.ActorType.SYSTEM, null, "MAPPING_TEST", "room", "1", null, null,
				"{\"bedStock\": 2}", "{\"bedStock\": 3}", "req_test");
		em.persist(log);
		em.flush();
		em.clear();

		AuditLog loaded = em.find(AuditLog.class, log.getId());
		assertThat(loaded.getOccurredAt()).isNotNull();
		assertThat(loaded.getAfterData()).contains("\"bedStock\"").contains("3");
	}

	@Test
	void participantAttendanceUsesCompositeKey() {
		Long pricingId = jdbc.queryForObject("SELECT id FROM pricing_version WHERE version_label = '2027-v1'", Long.class);
		em.createNativeQuery("""
				INSERT INTO booking (public_reference, primary_mobile, pricing_version_id, registration_total_paise,
				  accommodation_gross_paise, accommodation_subsidy_paise, payable_total_paise, terms_version, terms_accepted_at)
				VALUES ('MAPTEST01', '+919876543210', ?1, 20000, 0, 0, 20000, 't1', UTC_TIMESTAMP(3))""")
				.setParameter(1, pricingId).executeUpdate();
		Long bookingId = ((Number) em.createNativeQuery("SELECT LAST_INSERT_ID()").getSingleResult()).longValue();
		em.createNativeQuery("""
				INSERT INTO participant (booking_id, sort_order, full_name, entered_age, age_category, gender, church_name, place)
				VALUES (?1, 1, 'Mapping Test', 30, 'ADULT', 'FEMALE', 'Church', 'Place')""")
				.setParameter(1, bookingId).executeUpdate();
		Long participantId = ((Number) em.createNativeQuery("SELECT LAST_INSERT_ID()").getSingleResult()).longValue();

		em.persist(new ParticipantAttendance(participantId, LocalDate.of(2027, 1, 17)));
		em.flush();
		em.clear();

		ParticipantAttendance loaded = em.find(ParticipantAttendance.class,
				new ParticipantAttendance.Key(participantId, LocalDate.of(2027, 1, 17)));
		assertThat(loaded).isNotNull();
		assertThat(loaded.getId().getCampDate()).isEqualTo(LocalDate.of(2027, 1, 17));
	}

}
