package com.family.camp.settings;

import static com.family.camp.support.AdminTestSupport.as;
import static com.family.camp.support.AdminTestSupport.xsrf;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;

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
import com.family.camp.pricing.PricingVersionRepository;
import com.family.camp.support.AdminTestSupport;

import jakarta.persistence.EntityManager;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Transactional
@EnabledIf("com.family.camp.FamilyCampBackendApplicationTests#databaseConfigured")
class AdminSettingsAndPricingTest {

    @Autowired MockMvc mvc;
    @Autowired AdminTestSupport admins;
    @Autowired CampSettingsRepository settingsRepository;
    @Autowired PricingVersionRepository pricingRepository;
    @Autowired AuditLogRepository auditLogs;
    @Autowired EntityManager em;
    @Autowired CampSettingsService settingsService;

    AdminUser admin;

    @BeforeEach
    void setUp() {
        admin = admins.createAdmin("settings_admin");
    }

    private ResultActions send(MockHttpServletRequestBuilder req, String json) throws Exception {
        return mvc.perform(req.with(as(admin)).with(xsrf()).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private int settingsVersion() {
        em.clear();
        return settingsRepository.getSingleton().getVersion();
    }

    private int pricingVersion() {
        em.clear();
        return pricingRepository.findCurrent().orElseThrow().getVersion();
    }

    // ---------------------------------------------------------------- authorization

    @Test
    void settingsAndPricingRequireAdmin() throws Exception {
        mvc.perform(get("/api/v1/admin/settings/camp")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/v1/admin/pricing")).andExpect(status().isUnauthorized());
        mvc.perform(post("/api/v1/admin/pricing/publish-lock").with(xsrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":0,\"confirm\":true}"))
            .andExpect(status().isUnauthorized());
        // authenticated but without CSRF
        mvc.perform(post("/api/v1/admin/pricing/publish-lock").with(as(admin)).contentType(MediaType.APPLICATION_JSON)
                .content("{\"version\":0,\"confirm\":true}"))
            .andExpect(status().isForbidden());
        assertThat(pricingRepository.findCurrent().orElseThrow().isLocked()).isFalse();
    }

    // ---------------------------------------------------------------- settings

    @Test
    void getShowsSeededSettingsInIst() throws Exception {
        mvc.perform(get("/api/v1/admin/settings/camp").with(as(admin)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.registrationOpensAt").value("2026-12-26T00:00:00+05:30"))
            .andExpect(jsonPath("$.data.registrationClosesAt").value("2027-01-15T23:59:00+05:30"))
            .andExpect(jsonPath("$.data.registrationClosesAtExclusive").value("2027-01-16T00:00:00+05:30"))
            .andExpect(jsonPath("$.data.registrationMode").value("SCHEDULED"))
            .andExpect(jsonPath("$.data.pricingLocked").value(false))
            .andExpect(jsonPath("$.data.campDates.length()").value(3))
            .andExpect(jsonPath("$.data.accommodationNights[0]").value("2027-01-15"))
            .andExpect(jsonPath("$.data.accommodationNights[1]").value("2027-01-16"))
            .andExpect(jsonPath("$.data.businessZone").value("Asia/Kolkata"));
    }

    @Test
    void closingMinuteMeansAcceptedThroughTheEndOfThatMinute() {
        // A7: "closes 15 Jan 2027 23:59 IST" -> accepted up to 23:59:59.999, stored as exclusive 16 Jan 00:00 IST
        assertThat(settingsService.closingMinuteToExclusive(java.time.LocalDateTime.parse("2027-01-15T23:59")))
            .isEqualTo(Instant.parse("2027-01-15T18:30:00Z"));
        assertThat(settingsService.closingMinuteToExclusive(java.time.LocalDateTime.parse("2027-01-15T23:59:42")))
            .isEqualTo(Instant.parse("2027-01-15T18:30:00Z"));
        Instant exclusive = Instant.parse("2027-01-15T18:30:00Z");
        Instant opens = Instant.parse("2026-12-25T18:30:00Z");
        assertThat(RegistrationState.evaluate(CampSettings.RegistrationMode.SCHEDULED, opens, exclusive, true,
                Instant.parse("2027-01-15T18:29:59.999Z"))).isEqualTo(RegistrationState.OPEN);
        assertThat(RegistrationState.evaluate(CampSettings.RegistrationMode.SCHEDULED, opens, exclusive, true,
                exclusive)).isEqualTo(RegistrationState.CLOSED);
    }

    @Test
    void eventDetailsUpdateIsValidatedVersionedAndAudited() throws Exception {
        int v = settingsVersion();
        send(patch("/api/v1/admin/settings/camp"), "{\"eventName\":\"\",\"publicHelpEmail\":\"nope\",\"version\":" + v + "}")
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors.eventName").exists())
            .andExpect(jsonPath("$.error.fieldErrors.publicHelpEmail").exists());

        send(patch("/api/v1/admin/settings/camp"), "{\"eventName\":\"MGH Family Camp 2027\",\"publicHelpPhone\":\"+91 98765 43210\","
                + "\"publicHelpEmail\":\"help@example.org\",\"termsVersion\":\"v1\",\"version\":" + v + "}")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.eventName").value("MGH Family Camp 2027"))
            .andExpect(jsonPath("$.data.version").value(v + 1))
            .andExpect(jsonPath("$.data.updatedBy").value(admin.getId()));

        // stale version
        send(patch("/api/v1/admin/settings/camp"), "{\"eventName\":\"X\",\"version\":" + v + "}")
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("CONCURRENT_MODIFICATION"));

        AuditLog audit = auditLogs.findByActionOrderByIdDesc(AuditAction.EVENT_SETTINGS_CHANGED).getFirst();
        assertThat(audit.getAdminUserId()).isEqualTo(admin.getId());
        assertThat(audit.getBeforeData()).contains("\"eventName\"");
        assertThat(audit.getAfterData()).contains("MGH Family Camp 2027");
        assertThat(audit.getRequestId()).startsWith("req_");
    }

    @Test
    void registrationWindowIsEnteredInIstStoredInUtcAndRequiresReason() throws Exception {
        int v = settingsVersion();
        send(put("/api/v1/admin/settings/camp/registration-window"),
                "{\"opensAt\":\"2026-12-26T00:00:00\",\"closesAt\":\"2027-01-14T18:00:00\",\"version\":" + v + "}")
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors.reason").exists());
        send(put("/api/v1/admin/settings/camp/registration-window"),
                "{\"opensAt\":\"2026-12-26T00:00:00\",\"closesAt\":\"2026-12-25T23:59:00\",\"reason\":\"r\",\"version\":" + v + "}")
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors.closesAt").exists());

        send(put("/api/v1/admin/settings/camp/registration-window"),
                "{\"opensAt\":\"2026-12-26T00:00:00\",\"closesAt\":\"2027-01-14T17:59:00\",\"reason\":\"Close a day early\",\"version\":" + v + "}")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.registrationClosesAt").value("2027-01-14T17:59:00+05:30"))
            .andExpect(jsonPath("$.data.registrationClosesAtExclusive").value("2027-01-14T18:00:00+05:30"));

        em.clear();
        CampSettings s = settingsRepository.getSingleton();
        assertThat(s.getRegistrationOpensAt()).isEqualTo(Instant.parse("2026-12-25T18:30:00Z"));
        assertThat(s.getRegistrationClosesAt()).isEqualTo(Instant.parse("2027-01-14T12:30:00Z"));
        AuditLog audit = auditLogs.findByActionOrderByIdDesc(AuditAction.REGISTRATION_WINDOW_CHANGED).getFirst();
        assertThat(audit.getReason()).isEqualTo("Close a day early");
        assertThat(audit.getBeforeData()).contains("2027-01-15T18:30:00Z");
        assertThat(audit.getAfterData()).contains("2027-01-14T12:30:00Z");
    }

    @Test
    void pauseReopenAndInvalidTransitions() throws Exception {
        send(post("/api/v1/admin/settings/camp/registration/reopen"), "{\"reason\":\"x\",\"version\":" + settingsVersion() + "}")
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("INVALID_STATE_TRANSITION"));

        send(post("/api/v1/admin/settings/camp/registration/pause"), "{\"reason\":\"Venue issue\",\"version\":" + settingsVersion() + "}")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.registrationMode").value("PAUSED"))
            .andExpect(jsonPath("$.data.registrationState").value("PAUSED"))
            .andExpect(jsonPath("$.data.modeReason").value("Venue issue"));

        send(post("/api/v1/admin/settings/camp/registration/pause"), "{\"reason\":\"again\",\"version\":" + settingsVersion() + "}")
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("INVALID_STATE_TRANSITION"));

        send(post("/api/v1/admin/settings/camp/registration/reopen"), "{\"reason\":\"Resolved\",\"version\":" + settingsVersion() + "}")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.registrationMode").value("SCHEDULED"));

        assertThat(auditLogs.findByActionOrderByIdDesc(AuditAction.REGISTRATION_MODE_CHANGED))
            .extracting(AuditLog::getReason).startsWith("Resolved", "Venue issue");
    }

    @Test
    void permanentCloseRequiresConfirmationAndOnlyReopenLeavesIt() throws Exception {
        send(post("/api/v1/admin/settings/camp/registration/close-permanently"),
                "{\"reason\":\"Camp full\",\"confirm\":false,\"version\":" + settingsVersion() + "}")
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors.confirm").exists());

        send(post("/api/v1/admin/settings/camp/registration/close-permanently"),
                "{\"reason\":\"Camp full\",\"confirm\":true,\"version\":" + settingsVersion() + "}")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.registrationState").value("CLOSED_PERMANENTLY"));

        int v = settingsVersion();
        send(post("/api/v1/admin/settings/camp/registration/pause"), "{\"reason\":\"try\",\"version\":" + v + "}")
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("REGISTRATION_PERMANENTLY_CLOSED"));
        send(post("/api/v1/admin/settings/camp/registration/close-permanently"), "{\"reason\":\"again\",\"confirm\":true,\"version\":" + v + "}")
            .andExpect(jsonPath("$.error.code").value("REGISTRATION_PERMANENTLY_CLOSED"));
        send(put("/api/v1/admin/settings/camp/registration-window"),
                "{\"opensAt\":\"2026-12-26T00:00:00\",\"closesAt\":\"2027-02-01T00:00:00\",\"reason\":\"extend\",\"version\":" + v + "}")
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("REGISTRATION_PERMANENTLY_CLOSED"));

        em.clear();
        assertThat(settingsRepository.getSingleton().getRegistrationMode()).isEqualTo(CampSettings.RegistrationMode.CLOSED_PERMANENTLY);

        // A6 (approved): an admin may reopen through the UI, with a reason, audited.
        send(post("/api/v1/admin/settings/camp/registration/reopen"), "{\"reason\":\"Places added\",\"version\":" + v + "}")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.registrationMode").value("SCHEDULED"));
        send(post("/api/v1/admin/settings/camp/registration/reopen"), "{\"reason\":\"again\",\"version\":" + settingsVersion() + "}")
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("INVALID_STATE_TRANSITION"));
    }

    // ---------------------------------------------------------------- pricing

    @Test
    void draftPricingIsEditableAndValidated() throws Exception {
        mvc.perform(get("/api/v1/admin/pricing").with(as(admin)))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("DRAFT"))
            .andExpect(jsonPath("$.data.bedNetPerNightPaise").value(15000))
            .andExpect(jsonPath("$.data.matNetPerNightPaise").value(0));

        int v = pricingVersion();
        send(put("/api/v1/admin/pricing/draft"), pricesJson(20000, 10000, 30000, 30001, 10000, -1, v))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors.matSubsidyPerNightPaise").exists());
        send(put("/api/v1/admin/pricing/draft"), pricesJson(20000, 10000, 30000, 30001, 10000, 0, v))
            .andExpect(status().isBadRequest())
            .andExpect(jsonPath("$.error.fieldErrors.bedSubsidyPerNightPaise").exists());

        send(put("/api/v1/admin/pricing/draft"), pricesJson(25000, 12000, 35000, 15000, 12000, 2000, v))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.adultRegistrationFeePaise").value(25000))
            .andExpect(jsonPath("$.data.bedNetPerNightPaise").value(20000))
            .andExpect(jsonPath("$.data.matNetPerNightPaise").value(10000));

        AuditLog audit = auditLogs.findByActionOrderByIdDesc(AuditAction.PRICING_CHANGED).getFirst();
        assertThat(audit.getBeforeData()).contains("\"adultRegistrationFeePaise\":20000");
        assertThat(audit.getAfterData()).contains("\"adultRegistrationFeePaise\":25000");
    }

    @Test
    void publishLockIsPermanentAndEnforcedByTheApi() throws Exception {
        send(post("/api/v1/admin/pricing/publish-lock"), "{\"version\":" + pricingVersion() + ",\"confirm\":false}")
            .andExpect(status().isBadRequest());

        send(post("/api/v1/admin/pricing/publish-lock"), "{\"version\":" + pricingVersion() + ",\"confirm\":true}")
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.data.status").value("LOCKED"))
            .andExpect(jsonPath("$.data.lockedBy").value(admin.getId()))
            .andExpect(jsonPath("$.data.lockedAt").exists());

        int v = pricingVersion();
        send(put("/api/v1/admin/pricing/draft"), pricesJson(1, 1, 1, 0, 1, 0, v))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("PRICING_LOCKED"));
        send(post("/api/v1/admin/pricing/publish-lock"), "{\"version\":" + v + ",\"confirm\":true}")
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.error.code").value("PRICING_LOCKED"));
        // even with a stale version the answer is PRICING_LOCKED, not a version conflict
        send(put("/api/v1/admin/pricing/draft"), pricesJson(1, 1, 1, 0, 1, 0, v - 1))
            .andExpect(jsonPath("$.error.code").value("PRICING_LOCKED"));

        em.clear();
        var p = pricingRepository.findCurrent().orElseThrow();
        assertThat(p.isLocked()).isTrue();
        assertThat(p.getAdultRegistrationFeePaise()).isEqualTo(20000);
        assertThat(auditLogs.findByActionOrderByIdDesc(AuditAction.PRICING_LOCKED)).hasSize(1);

        // pricing lock now lets the registration state evaluate to OPEN/NOT_YET_OPEN rather than PRICING_NOT_LOCKED
        mvc.perform(get("/api/v1/admin/settings/camp").with(as(admin)))
            .andExpect(jsonPath("$.data.pricingLocked").value(true));
    }

    private static String pricesJson(long adult, long child, long bedGross, long bedSub, long matGross, long matSub, int version) {
        return "{\"adultRegistrationFeePaise\":" + adult + ",\"childRegistrationFeePaise\":" + child
                + ",\"bedGrossPerNightPaise\":" + bedGross + ",\"bedSubsidyPerNightPaise\":" + bedSub
                + ",\"matGrossPerNightPaise\":" + matGross + ",\"matSubsidyPerNightPaise\":" + matSub
                + ",\"version\":" + version + "}";
    }
}
