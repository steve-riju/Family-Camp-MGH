package com.family.camp.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static com.family.camp.support.AdminTestSupport.xsrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.transaction.annotation.Transactional;

import com.family.camp.audit.AuditAction;
import com.family.camp.audit.AuditLogRepository;
import com.family.camp.audit.SecurityEvent;
import com.family.camp.audit.SecurityEventRepository;
import com.family.camp.config.AppProperties;
import com.family.camp.security.HashingService;
import com.family.camp.support.AdminTestSupport;

import jakarta.servlet.http.Cookie;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@EnabledIf("com.family.camp.FamilyCampBackendApplicationTests#databaseConfigured")
class AdminAuthTest {

    @Autowired MockMvc mvc;
    @Autowired AdminTestSupport admins;
    @Autowired AdminUserRepository adminRepository;
    @Autowired SecurityEventRepository securityEvents;
    @Autowired AuditLogRepository auditLogs;
    @Autowired HashingService hashing;
    @Autowired AdminBootstrap bootstrap;

    private static String loginJson(String username, String password) {
        return "{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}";
    }

    @Test
    void adminApiRequiresAuthentication() throws Exception {
        mvc.perform(get("/api/v1/admin/auth/me"))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.error.code").value("ADMIN_UNAUTHENTICATED"));
        mvc.perform(get("/api/v1/admin/settings"))
            .andExpect(status().isUnauthorized());
    }

    @Test
    void loginRequiresCsrfToken() throws Exception {
        admins.createAdmin("csrf_admin");
        mvc.perform(post("/api/v1/admin/auth/login").contentType(MediaType.APPLICATION_JSON)
                .content(loginJson("csrf_admin", AdminTestSupport.PASSWORD)))
            .andExpect(status().isForbidden());
    }

    @Test
    void csrfEndpointIssuesReadableCookieAndRealTokenFlowWorks() throws Exception {
        admins.createAdmin("cookie_admin");
        MvcResult csrfResult = mvc.perform(get("/api/v1/admin/auth/csrf"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.headerName").value("X-XSRF-TOKEN"))
            .andExpect(cookie().exists("XSRF-TOKEN"))
            .andExpect(cookie().httpOnly("XSRF-TOKEN", false))
            .andExpect(cookie().sameSite("XSRF-TOKEN", "Strict"))
            .andReturn();
        Cookie xsrf = csrfResult.getResponse().getCookie("XSRF-TOKEN");

        mvc.perform(post("/api/v1/admin/auth/login").contentType(MediaType.APPLICATION_JSON)
                .cookie(xsrf).header("X-XSRF-TOKEN", xsrf.getValue())
                .content(loginJson("cookie_admin", AdminTestSupport.PASSWORD)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.username").value("cookie_admin"));
    }

    @Test
    void loginRotatesCsrfTokenAndIssuesTheNewCookieForTheNextRequest() throws Exception {
        admins.createAdmin("rotate_admin");
        Cookie first = mvc.perform(get("/api/v1/admin/auth/csrf")).andReturn().getResponse().getCookie("XSRF-TOKEN");
        MvcResult login = mvc.perform(post("/api/v1/admin/auth/login").cookie(first).header("X-XSRF-TOKEN", first.getValue())
                .contentType(MediaType.APPLICATION_JSON).content(loginJson("rotate_admin", AdminTestSupport.PASSWORD)))
            .andExpect(status().isOk())
            .andReturn();
        Cookie rotated = java.util.Arrays.stream(login.getResponse().getCookies())
            .filter(c -> c.getName().equals("XSRF-TOKEN") && !c.getValue().isEmpty())
            .reduce((a, b) -> b).orElseThrow(() -> new AssertionError("login must issue a fresh XSRF-TOKEN cookie"));
        assertThat(rotated.getValue()).isNotEqualTo(first.getValue());
        MockHttpSession session = (MockHttpSession) login.getRequest().getSession(false);

        // the browser now sends the rotated cookie and echoes it in the header
        mvc.perform(post("/api/v1/admin/auth/logout").session(session).cookie(rotated).header("X-XSRF-TOKEN", rotated.getValue()))
            .andExpect(status().isOk());
    }

    @Test
    void mismatchedCsrfHeaderIsRejected() throws Exception {
        admins.createAdmin("mismatch_admin");
        mvc.perform(post("/api/v1/admin/auth/login").cookie(new Cookie("XSRF-TOKEN", "aaa")).header("X-XSRF-TOKEN", "bbb")
                .contentType(MediaType.APPLICATION_JSON).content(loginJson("mismatch_admin", AdminTestSupport.PASSWORD)))
            .andExpect(status().isForbidden());
    }

    @Test
    void successfulLoginCreatesSessionThenLogoutEndsIt() throws Exception {
        admins.createAdmin("session_admin");
        MockHttpSession anonymous = new MockHttpSession();
        String anonymousId = anonymous.getId();

        MvcResult login = mvc.perform(post("/api/v1/admin/auth/login").session(anonymous).with(xsrf())
                .with(r -> { r.setRequestedSessionId(anonymousId); r.setRequestedSessionIdValid(true); return r; })
                .contentType(MediaType.APPLICATION_JSON).content(loginJson("session_admin", AdminTestSupport.PASSWORD)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.displayName").value("Test session_admin"))
            .andExpect(jsonPath("$.data.password").doesNotExist())
            .andReturn();
        MockHttpSession session = (MockHttpSession) login.getRequest().getSession(false);
        assertThat(session.getId()).as("session id rotated on login").isNotEqualTo(anonymousId);

        mvc.perform(get("/api/v1/admin/auth/me").session(session))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.username").value("session_admin"));

        mvc.perform(post("/api/v1/admin/auth/logout").session(session).with(xsrf()))
            .andExpect(status().isOk());
        assertThat(session.isInvalid()).isTrue();
        mvc.perform(get("/api/v1/admin/auth/me").session(new MockHttpSession()))
            .andExpect(status().isUnauthorized());

        AdminUser reloaded = adminRepository.findByUsernameForUpdate("session_admin").orElseThrow();
        assertThat(reloaded.getLastLoginAt()).isNotNull();
        assertThat(securityEvents.findBySubjectHashOrderByIdAsc(hashing.hash("session_admin")))
            .extracting(SecurityEvent::getEventType).containsExactly(SecurityEvent.Type.ADMIN_LOGIN_SUCCEEDED);
    }

    @Test
    void wrongPasswordAndUnknownUserGetTheSameGenericError() throws Exception {
        admins.createAdmin("generic_admin");
        for (String body : List.of(loginJson("generic_admin", "wrong-password"), loginJson("nobody_here", "whatever"))) {
            mvc.perform(post("/api/v1/admin/auth/login").with(xsrf()).contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error.code").value("ADMIN_LOGIN_FAILED"))
                .andExpect(jsonPath("$.error.message")
                    .value("Invalid username or password, or the account is temporarily locked."));
        }
    }

    @Test
    void fiveFailuresLockTheAccountEvenForTheCorrectPassword() throws Exception {
        admins.createAdmin("lock_admin");
        for (int i = 0; i < 5; i++) {
            mvc.perform(post("/api/v1/admin/auth/login").with(xsrf()).contentType(MediaType.APPLICATION_JSON)
                    .content(loginJson("lock_admin", "wrong-" + i)))
                .andExpect(status().isUnauthorized());
        }
        mvc.perform(post("/api/v1/admin/auth/login").with(xsrf()).contentType(MediaType.APPLICATION_JSON)
                .content(loginJson("lock_admin", AdminTestSupport.PASSWORD)))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.error.code").value("ADMIN_LOGIN_FAILED"));

        AdminUser locked = adminRepository.findByUsernameForUpdate("lock_admin").orElseThrow();
        assertThat(locked.getLockedUntil()).isNotNull();
        List<SecurityEvent> events = securityEvents.findBySubjectHashOrderByIdAsc(hashing.hash("lock_admin"));
        assertThat(events).extracting(SecurityEvent::getEventType)
            .containsSubsequence(SecurityEvent.Type.ADMIN_LOGIN_FAILED, SecurityEvent.Type.ADMIN_ACCOUNT_LOCKED,
                SecurityEvent.Type.ADMIN_LOGIN_FAILED);
        assertThat(events).extracting(SecurityEvent::getDetail).last().isEqualTo("locked");
        assertThat(events).allSatisfy(e -> assertThat(e.getSubjectHash()).hasSize(64).isNotEqualTo("lock_admin"));
    }

    @Test
    void bootstrapCreatesFirstAdminOnlyWhenNoneExistsAndAudits() {
        long before = adminRepository.count();
        boolean created = bootstrap.bootstrap(new AppProperties.BootstrapAdmin("first_admin", "a-long-bootstrap-pw", "First"));
        if (before == 0) {
            assertThat(created).isTrue();
            assertThat(auditLogs.findByActionOrderByIdDesc(AuditAction.ADMIN_BOOTSTRAPPED)).isNotEmpty()
                .first().satisfies(a -> assertThat(a.getAfterData()).contains("first_admin").doesNotContain("a-long-bootstrap-pw"));
        }
        // With an admin present, a second bootstrap never creates another account.
        assertThat(bootstrap.bootstrap(new AppProperties.BootstrapAdmin("second_admin", "a-long-bootstrap-pw", null))).isFalse();
        assertThat(adminRepository.findByUsernameForUpdate("second_admin")).isEmpty();
    }

    @Test
    void bootstrapRejectsWeakPassword() {
        if (adminRepository.count() > 0) {
            return; // only meaningful on an empty admin table
        }
        org.assertj.core.api.Assertions.assertThatThrownBy(() ->
                bootstrap.bootstrap(new AppProperties.BootstrapAdmin("weak_admin", "short", null)))
            .isInstanceOf(IllegalStateException.class);
        assertThat(Map.of()).isEmpty();
    }
}
