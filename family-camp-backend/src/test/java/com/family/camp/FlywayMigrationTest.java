package com.family.camp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.Map;

import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

/**
 * Verifies the Flyway migrations (docs/17 v0.3) against the real MySQL test schema
 * (family_camp_test). Read-only apart from statements the database must reject.
 */
@SpringBootTest
@ActiveProfiles("test")
@EnabledIf("com.family.camp.FamilyCampBackendApplicationTests#databaseConfigured")
class FlywayMigrationTest {

	@Autowired
	private Flyway flyway;

	@Autowired
	private JdbcTemplate jdbc;

	@Test
	void allMigrationsAppliedAndNonePending() {
		var info = flyway.info();
		assertThat(info.current().getVersion().getVersion()).isEqualTo("12");
		assertThat(info.pending()).isEmpty();
		assertThat(info.applied()).extracting(MigrationInfo::getState)
				.allMatch(state -> state.isApplied() && !state.isFailed());
	}

	@Test
	void schemaObjectsMatchTheApprovedProposal() {
		Integer tables = jdbc.queryForObject("""
				SELECT COUNT(*) FROM information_schema.TABLES
				 WHERE TABLE_SCHEMA = DATABASE() AND TABLE_TYPE = 'BASE TABLE'
				   AND TABLE_NAME <> 'flyway_schema_history'""", Integer.class);
		Integer views = jdbc.queryForObject(
				"SELECT COUNT(*) FROM information_schema.VIEWS WHERE TABLE_SCHEMA = DATABASE()", Integer.class);
		Integer mixedCase = jdbc.queryForObject("""
				SELECT COUNT(*) FROM information_schema.TABLES
				 WHERE TABLE_SCHEMA = DATABASE() AND BINARY TABLE_NAME <> LOWER(TABLE_NAME)""", Integer.class);

		assertThat(tables).isEqualTo(34);
		assertThat(views).isEqualTo(9);
		assertThat(mixedCase).as("all identifiers lowercase (A17)").isZero();
	}

	@Test
	void referenceDataIsSeeded() {
		assertThat(jdbc.queryForList("SELECT camp_date FROM camp_date ORDER BY sort_order", String.class))
				.containsExactly("2027-01-15", "2027-01-16", "2027-01-17");
		assertThat(jdbc.queryForList("SELECT night_date FROM camp_night ORDER BY sort_order", String.class))
				.containsExactly("2027-01-15", "2027-01-16");

		List<Map<String, Object>> pools = jdbc.queryForList(
				"SELECT accommodation_type, pool_code, total_quantity FROM inventory_pool");
		assertThat(pools).hasSize(6);

		// Registration window stored in UTC: 26 Dec 2026 00:00 IST to 16 Jan 2027 00:00 IST (exclusive).
		Map<String, Object> settings = jdbc.queryForMap("""
				SELECT DATE_FORMAT(registration_opens_at, '%Y-%m-%d %H:%i') AS opens_utc,
				       DATE_FORMAT(registration_closes_at, '%Y-%m-%d %H:%i') AS closes_utc,
				       registration_mode
				  FROM camp_settings WHERE id = 1""");
		assertThat(settings).containsEntry("opens_utc", "2026-12-25 18:30")
				.containsEntry("closes_utc", "2027-01-15 18:30")
				.containsEntry("registration_mode", "SCHEDULED");

		Map<String, Object> pricing = jdbc.queryForMap("""
				SELECT status, adult_registration_fee_paise, child_registration_fee_paise,
				       bed_gross_per_night_paise, bed_subsidy_per_night_paise,
				       mat_gross_per_night_paise, mat_subsidy_per_night_paise
				  FROM pricing_version WHERE version_label = '2027-v1'""");
		assertThat(pricing).containsEntry("status", "DRAFT")
				.containsEntry("adult_registration_fee_paise", 20000L)
				.containsEntry("child_registration_fee_paise", 10000L)
				.containsEntry("bed_gross_per_night_paise", 30000L)
				.containsEntry("bed_subsidy_per_night_paise", 15000L)
				.containsEntry("mat_gross_per_night_paise", 10000L)
				.containsEntry("mat_subsidy_per_night_paise", 10000L);
	}

	@Test
	void databaseRejectsOverbooking() {
		// Seeded pools have total 0, so holding even one unit must violate ck_pool_no_overbooking.
		assertThatThrownBy(() -> jdbc.update(
				"UPDATE inventory_pool SET held_quantity = held_quantity + 1 WHERE night_date = '2027-01-15' "
						+ "AND accommodation_type = 'MAT' AND pool_code = 'MALE'"))
				.isInstanceOf(DataAccessException.class)
				.hasMessageContaining("ck_pool_no_overbooking");
	}

}
