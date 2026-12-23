package com.family.camp.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.annotation.Transactional;

import com.family.camp.audit.AuditAction;
import com.family.camp.security.AdminSessionPolicy;
import com.family.camp.support.AdminTestSupport;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** Admin management, password change, session revocation and the inactivity rule, through real sessions. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@TestPropertySource(properties = "app.bootstrap-admin.password=" + AdminAccountFlowTest.INITIAL)
@EnabledIf("com.family.camp.FamilyCampBackendApplicationTests#databaseConfigured")
class AdminAccountFlowTest {

    static final String INITIAL = "Shared-Initial-Pass";

    @Autowired MockMvc mvc;
    @Autowired AdminTestSupport admins;
    @Autowired JdbcTemplate jdbc;
    @Autowired ObjectMapper json;

    private MockHttpSession login(String username, String password) throws Exception {
        return (MockHttpSession) mvc.perform(post("/api/v1/admin/auth/login").with(AdminTestSupport.xsrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
            .andExpect(status().isOk())
            .andReturn().getRequest().getSession(false);
    }

    private void loginFails(String username, String password) throws Exception {
        mvc.perform(post("/api/v1/admin/auth/login").with(AdminTestSupport.xsrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.error.code").value("ADMIN_LOGIN_FAILED"));
    }

    private org.springframework.test.web.servlet.ResultActions changePassword(MockHttpSession s, String current,
            String next, String confirm) throws Exception {
        return mvc.perform(post("/api/v1/admin/auth/password").session(s).with(AdminTestSupport.xsrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"currentPassword\":\"" + current + "\",\"newPassword\":\"" + next
                        + "\",\"confirmPassword\":\"" + confirm + "\"}"));
    }

    private int countAudit(String action, long entityId) {
        return jdbc.queryForObject("select count(*) from audit_log where action = ? and entity_id = ?", Integer.class,
                action, String.valueOf(entityId));
    }

    @Test
    void createLoginChangePasswordAndDisable() throws Exception {
        admins.createAdmin("mgr_owner");
        MockHttpSession owner = login("mgr_owner", AdminTestSupport.PASSWORD);

        // Add an administrator: the response never contains a password
        String created = mvc.perform(post("/api/v1/admin/admins").session(owner).with(AdminTestSupport.xsrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"displayName\":\"New Helper\",\"username\":\"mgr_helper\",\"email\":\"\"}"))
            .andExpect(status().isCreated())
            .andExpect(jsonPath("$.data.usingInitialPassword").value(true))
            .andExpect(jsonPath("$.data.status").value("ACTIVE"))
            .andReturn().getResponse().getContentAsString();
        assertThat(created).doesNotContain(INITIAL).doesNotContain("\"password\"").doesNotContain("passwordHash");
        long helperId = json.readTree(created).path("data").path("id").asLong();
        assertThat(countAudit(AuditAction.ADMIN_CREATED, helperId)).isEqualTo(1);
        String storedHash = jdbc.queryForObject("select password_hash from admin_user where id = ?", String.class, helperId);
        assertThat(storedHash).startsWith("$2").doesNotContain(INITIAL);

        // Duplicate username (case-insensitive)
        mvc.perform(post("/api/v1/admin/admins").session(owner).with(AdminTestSupport.xsrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"displayName\":\"X\",\"username\":\"MGR_HELPER\"}"))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors.username").exists());

        // New admin logs in with the shared initial password; two sessions
        MockHttpSession helper = login("mgr_helper", INITIAL);
        MockHttpSession helperOther = login("mgr_helper", INITIAL);
        mvc.perform(get("/api/v1/admin/auth/me").session(helper))
            .andExpect(jsonPath("$.data.usingInitialPassword").value(true));

        // Password change validation
        changePassword(helper, INITIAL, "brand-new-pass", "brand-new-pasS")
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.fieldErrors.confirmPassword").exists());
        changePassword(helper, "wrong-current", "brand-new-pass", "brand-new-pass")
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.fieldErrors.currentPassword").exists());
        changePassword(helper, INITIAL, INITIAL, INITIAL)
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.fieldErrors.newPassword").exists());
        changePassword(helper, INITIAL, "short", "short")
            .andExpect(status().isBadRequest()).andExpect(jsonPath("$.error.fieldErrors.newPassword").exists());

        // Success: this session continues, the other one is revoked
        String changed = changePassword(helper, INITIAL, "brand-new-pass", "brand-new-pass")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.usingInitialPassword").value(false))
            .andReturn().getResponse().getContentAsString();
        assertThat(changed).doesNotContain("brand-new-pass");
        assertThat(countAudit(AuditAction.ADMIN_PASSWORD_CHANGED, helperId)).isEqualTo(1);
        mvc.perform(get("/api/v1/admin/auth/me").session(helper)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/admin/auth/me").session(helperOther))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.error.code").value("ADMIN_SESSION_REVOKED"));
        assertThat(helperOther.isInvalid()).isTrue();

        // Old password no longer opens new sessions; the new one does
        loginFails("mgr_helper", INITIAL);
        login("mgr_helper", "brand-new-pass");

        // Cannot remove yourself
        int ownerVersion = jdbc.queryForObject("select version from admin_user where username = 'mgr_owner'", Integer.class);
        long ownerId = jdbc.queryForObject("select id from admin_user where username = 'mgr_owner'", Long.class);
        mvc.perform(post("/api/v1/admin/admins/" + ownerId + "/disable").session(owner).with(AdminTestSupport.xsrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":" + ownerVersion + "}"))
            .andExpect(status().isConflict());

        // Stale version is refused
        int helperVersion = jdbc.queryForObject("select version from admin_user where id = ?", Integer.class, helperId);
        mvc.perform(post("/api/v1/admin/admins/" + helperId + "/disable").session(owner).with(AdminTestSupport.xsrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":" + (helperVersion - 1) + "}"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("CONCURRENT_MODIFICATION"));

        // Remove (disable) the helper: their live session ends immediately and they cannot log in
        mvc.perform(post("/api/v1/admin/admins/" + helperId + "/disable").session(owner).with(AdminTestSupport.xsrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"version\":" + helperVersion + ",\"reason\":\"left team\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("DISABLED"));
        assertThat(countAudit(AuditAction.ADMIN_DISABLED, helperId)).isEqualTo(1);
        mvc.perform(get("/api/v1/admin/dashboard/summary").session(helper))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.error.code").value("ADMIN_SESSION_REVOKED"));
        loginFails("mgr_helper", "brand-new-pass");

        // Listing shows both, marks "you"
        String list = mvc.perform(get("/api/v1/admin/admins").session(owner)).andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();
        JsonNode items = json.readTree(list).path("data");
        boolean sawOwnerAsYou = false;
        for (JsonNode n : items) {
            if (n.path("username").asString().equals("mgr_owner")) {
                sawOwnerAsYou = n.path("you").asBoolean();
            }
        }
        assertThat(sawOwnerAsYou).isTrue();
    }

    @Test
    void inactivityWarningExtendAndExpiry() throws Exception {
        admins.createAdmin("idle_admin");
        MockHttpSession s = login("idle_admin", AdminTestSupport.PASSWORD);
        long now = Instant.now().toEpochMilli();

        // Status check does not count as activity
        long tenMinAgo = now - 10 * 60_000L;
        s.setAttribute(AdminSessionPolicy.LAST_ACTIVITY, tenMinAgo);
        mvc.perform(get("/api/v1/admin/auth/session").session(s))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.state").value("ACTIVE"))
            .andExpect(jsonPath("$.data.idleTimeoutSeconds").value(900))
            .andExpect(jsonPath("$.data.graceSeconds").value(120));
        assertThat(s.getAttribute(AdminSessionPolicy.LAST_ACTIVITY)).isEqualTo(tenMinAgo);

        // A real admin call does
        mvc.perform(get("/api/v1/admin/auth/me").session(s)).andExpect(status().isOk());
        assertThat((Long) s.getAttribute(AdminSessionPolicy.LAST_ACTIVITY)).isGreaterThan(tenMinAgo);

        // 16 minutes idle: warning state; ordinary calls refused, status allowed, extend restores
        s.setAttribute(AdminSessionPolicy.LAST_ACTIVITY, now - 16 * 60_000L);
        mvc.perform(get("/api/v1/admin/dashboard/summary").session(s))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.error.code").value("ADMIN_SESSION_IDLE"));
        assertThat(s.isInvalid()).isFalse();
        mvc.perform(get("/api/v1/admin/auth/session").session(s))
            .andExpect(jsonPath("$.data.state").value("IDLE_WARNING"));
        mvc.perform(post("/api/v1/admin/auth/session/extend").session(s).with(AdminTestSupport.xsrf()))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.state").value("ACTIVE"));
        mvc.perform(get("/api/v1/admin/dashboard/summary").session(s)).andExpect(status().isOk());

        // 18 minutes idle: the session is gone, extend cannot revive it
        s.setAttribute(AdminSessionPolicy.LAST_ACTIVITY, Instant.now().minus(18, ChronoUnit.MINUTES).toEpochMilli());
        mvc.perform(post("/api/v1/admin/auth/session/extend").session(s).with(AdminTestSupport.xsrf()))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.error.code").value("ADMIN_SESSION_EXPIRED"));
        assertThat(s.isInvalid()).isTrue();
    }
}
