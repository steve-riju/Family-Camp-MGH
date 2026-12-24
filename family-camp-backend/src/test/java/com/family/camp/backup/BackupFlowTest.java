package com.family.camp.backup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import com.family.camp.admin.AdminUser;
import com.family.camp.audit.AuditAction;
import com.family.camp.support.AdminTestSupport;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * Database backup end to end: password step-up, background build, download of the ZIP (once), audit. Not
 * {@code @Transactional}: the backup thread reads committed data, so the admins it creates are removed afterwards.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@EnabledIf("com.family.camp.FamilyCampBackendApplicationTests#databaseConfigured")
class BackupFlowTest {

    @Autowired MockMvc mvc;
    @Autowired AdminTestSupport admins;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;

    private AdminUser owner;
    private AdminUser other;

    @AfterEach
    void cleanUp() {
        for (AdminUser a : new AdminUser[] { owner, other }) {
            if (a != null) {
                jdbc.update("DELETE FROM audit_log WHERE admin_user_id = ?", a.getId());
                jdbc.update("DELETE FROM admin_user WHERE id = ?", a.getId());
            }
        }
        jdbc.update("DELETE FROM security_event WHERE detail LIKE 'database backup%'");
    }

    private JsonNode start(AdminUser admin, String password, int expectedStatus) throws Exception {
        String body = mvc.perform(post("/api/v1/admin/backup").with(AdminTestSupport.as(admin)).with(AdminTestSupport.xsrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"" + password + "\"}"))
            .andExpect(status().is(expectedStatus))
            .andReturn().getResponse().getContentAsString();
        assertThat(body).doesNotContain(password);
        return json.readTree(body);
    }

    private JsonNode backupStatus(AdminUser admin) throws Exception {
        return json.readTree(mvc.perform(get("/api/v1/admin/backup").with(AdminTestSupport.as(admin)))
            .andExpect(status().isOk()).andReturn().getResponse().getContentAsString()).path("data");
    }

    @Test
    void passwordStepUpBuildDownloadOnceAndAudit() throws Exception {
        owner = admins.createAdmin("bk_owner");
        other = admins.createAdmin("bk_other");

        String wrongEvents = "SELECT COUNT(*) FROM security_event WHERE detail = 'database backup: wrong password'";
        int eventsBefore = jdbc.queryForObject(wrongEvents, Integer.class);

        // Wrong password: field error, counted towards the lockout, recorded as a security event, no backup
        JsonNode wrong = start(owner, "not-my-password", 400);
        assertThat(wrong.path("error").path("code").asText()).isEqualTo("VALIDATION_ERROR");
        assertThat(wrong.path("error").path("fieldErrors").path("password").asText()).isNotBlank();
        assertThat(jdbc.queryForObject("SELECT failed_login_count FROM admin_user WHERE id = ?", Integer.class,
                owner.getId())).isEqualTo(1);
        assertThat(jdbc.queryForObject(wrongEvents, Integer.class)).isEqualTo(eventsBefore + 1);

        // Right password: starts in the background
        JsonNode started = start(owner, AdminTestSupport.PASSWORD, 200).path("data");
        String id = started.path("id").asText();
        assertThat(started.path("state").asText()).isIn("RUNNING", "READY");
        assertThat(started.path("mine").asBoolean()).isTrue();

        JsonNode s = backupStatus(owner);
        for (int i = 0; i < 600 && "RUNNING".equals(s.path("state").asText()); i++) {
            Thread.sleep(100);
            s = backupStatus(owner);
        }
        assertThat(s.path("state").asText()).isEqualTo("READY");
        assertThat(s.path("tablesDone").asInt()).isEqualTo(s.path("tablesTotal").asInt()).isPositive();
        assertThat(s.path("sizeBytes").asLong()).isPositive();
        assertThat(s.path("expiresAt").isNull()).isFalse();

        // Another admin sees it, but may not download it
        assertThat(backupStatus(other).path("mine").asBoolean()).isFalse();
        mvc.perform(get("/api/v1/admin/backup/" + id + "/download").with(AdminTestSupport.as(other)))
            .andExpect(status().isForbidden());

        // Download: a ZIP of SQL files
        var res = mvc.perform(get("/api/v1/admin/backup/" + id + "/download").with(AdminTestSupport.as(owner)))
            .andExpect(status().isOk())
            .andReturn().getResponse();
        assertThat(res.getContentType()).isEqualTo("application/zip");
        assertThat(res.getHeader("Content-Disposition")).contains("family-camp-backup-").contains(".zip");
        assertThat(res.getHeader("Cache-Control")).isEqualTo("no-store");
        Map<String, String> files = unzip(res.getContentAsByteArray());

        String full = files.entrySet().stream().filter(e -> e.getKey().matches("family_camp_\\d{8}-\\d{4}\\.sql"))
            .map(Map.Entry::getValue).findFirst().orElseThrow();
        assertThat(full).contains("CREATE TABLE `booking`").contains("CREATE TABLE `flyway_schema_history`")
            .contains("INSERT INTO `flyway_schema_history`").contains("INSERT INTO `camp_settings`")
            .contains("VIEW `v_booking_financials`").doesNotContain("DEFINER=")
            .contains("SET FOREIGN_KEY_CHECKS=@OLD_FOREIGN_KEY_CHECKS");
        // Generated columns are computed by MySQL on restore and must not be inserted (found by the restore drill)
        assertThat(insertHeader(full, "inventory_pool")).contains("`total_quantity`").doesNotContain("`available_quantity`")
            .contains("`updated_at`"); // DEFAULT CURRENT_TIMESTAMP columns are real data and must be kept
        assertThat(insertHeader(full, "pricing_version")).contains("`status`").doesNotContain("`locked_flag`").contains("`created_at`");
        assertThat(full).contains("`available_quantity` int GENERATED ALWAYS AS");
        assertThat(full.indexOf("CREATE TABLE `room`")).isLessThan(full.indexOf("VIEW `v_room_occupancy`"));
        assertThat(files).containsKeys("tables/booking.sql", "tables/admin_user.sql", "views.sql", "manifest.json", "README.txt");
        assertThat(files.get("tables/camp_settings.sql")).contains("INSERT INTO `camp_settings`").doesNotContain("`booking`");

        JsonNode manifest = json.readTree(files.get("manifest.json"));
        assertThat(manifest.path("tables").path("flyway_schema_history").asLong()).isPositive();
        assertThat(manifest.path("sha256").path("tables/booking.sql").asText()).hasSize(64);

        // Downloaded once: the server copy is gone
        assertThat(backupStatus(owner).path("state").asText()).isEqualTo("DOWNLOADED");
        mvc.perform(get("/api/v1/admin/backup/" + id + "/download").with(AdminTestSupport.as(owner)))
            .andExpect(status().isGone())
            .andExpect(jsonPath("$.error.code").value("BACKUP_NOT_AVAILABLE"));

        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = ? AND entity_id = ? AND admin_user_id = ?",
                Integer.class, AuditAction.DATABASE_BACKUP_CREATED, id, owner.getId())).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM audit_log WHERE action = ? AND entity_id = ? AND admin_user_id = ?",
                Integer.class, AuditAction.DATABASE_BACKUP_DOWNLOADED, id, owner.getId())).isEqualTo(1);
    }

    @Test
    void requiresAdminAndCsrf() throws Exception {
        mvc.perform(get("/api/v1/admin/backup")).andExpect(status().isUnauthorized());
        owner = admins.createAdmin("bk_csrf");
        mvc.perform(post("/api/v1/admin/backup").with(AdminTestSupport.as(owner))
                .contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"x\"}"))
            .andExpect(status().isForbidden());
    }

    /** The column list of the first INSERT for a table. */
    private static String insertHeader(String sql, String table) {
        int i = sql.indexOf("INSERT INTO `" + table + "` (");
        assertThat(i).as("rows of " + table).isNotNegative();
        return sql.substring(i, sql.indexOf(") VALUES", i));
    }

    private static Map<String, String> unzip(byte[] zip) throws Exception {
        Map<String, String> files = new LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(zip), StandardCharsets.UTF_8)) {
            ZipEntry e;
            while ((e = in.getNextEntry()) != null) {
                files.put(e.getName(), new String(in.readAllBytes(), StandardCharsets.UTF_8));
            }
        }
        return files;
    }
}
