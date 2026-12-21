package com.family.camp;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

/**
 * Full context start against the real MySQL test schema (family_camp_test): datasource,
 * Flyway and Hibernate validation. Runs when DB credentials are available via environment
 * variables or the git-ignored .env file; otherwise reported as SKIPPED (never silently passed).
 */
@SpringBootTest
@ActiveProfiles("test")
@EnabledIf("databaseConfigured")
class FamilyCampBackendApplicationTests {

	static boolean databaseConfigured() {
		return System.getenv("DB_PASSWORD") != null || Files.isRegularFile(Path.of(".env"));
	}

	@Test
	void contextLoads() {
	}

}
