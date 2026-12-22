package com.family.camp.settings;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.family.camp.audit.AuditAction;
import com.family.camp.audit.AuditService;
import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;
import com.family.camp.config.AppProperties;
import com.family.camp.pricing.PricingVersion;
import com.family.camp.pricing.PricingVersionRepository;
import com.family.camp.security.CurrentAdmin;
import com.family.camp.settings.AdminSettingsDtos.CampSettingsView;
import com.family.camp.settings.AdminSettingsDtos.ClosePermanentlyRequest;
import com.family.camp.settings.AdminSettingsDtos.RegistrationModeRequest;
import com.family.camp.settings.AdminSettingsDtos.UpdateEventSettingsRequest;
import com.family.camp.settings.AdminSettingsDtos.UpdateRegistrationWindowRequest;

/**
 * Event and registration settings (D1). Every change locks the singleton row, checks the client's
 * version (no lost updates), and writes an audit entry with before/after values. While CLOSED_PERMANENTLY
 * only reopen is accepted (A6, approved 22 Dec 2026); window and pause changes need a reopen first.
 */
@Service
public class CampSettingsService {

    private static final String ENTITY = "camp_settings";
    private static final java.time.Duration CLOSING_MINUTE = java.time.Duration.ofMinutes(1);

    private final CampSettingsRepository settingsRepository;
    private final CampDateRepository campDateRepository;
    private final CampNightRepository campNightRepository;
    private final PricingVersionRepository pricingRepository;
    private final AuditService auditService;
    private final ZoneId businessZone;
    private final java.time.Duration holdDuration;
    private final Clock clock;

    public CampSettingsService(CampSettingsRepository settingsRepository, CampDateRepository campDateRepository,
            CampNightRepository campNightRepository, PricingVersionRepository pricingRepository,
            AuditService auditService, AppProperties props, Clock clock) {
        this.settingsRepository = settingsRepository;
        this.campDateRepository = campDateRepository;
        this.campNightRepository = campNightRepository;
        this.pricingRepository = pricingRepository;
        this.auditService = auditService;
        this.businessZone = props.businessZone();
        this.holdDuration = props.booking().holdDuration();
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public CampSettingsView get() {
        return toView(settingsRepository.getSingleton());
    }

    @Transactional(readOnly = true)
    public PublicCampController.PublicCampView publicView() {
        CampSettings s = settingsRepository.getSingleton();
        PricingVersion published = pricingRepository.findCurrent().filter(PricingVersion::isLocked).orElse(null);
        RegistrationState state = RegistrationState.evaluate(s.getRegistrationMode(), s.getRegistrationOpensAt(),
                s.getRegistrationClosesAt(), published != null, clock.instant());
        PublicCampController.PublicRegistrationStatus status = switch (state) {
            case OPEN -> PublicCampController.PublicRegistrationStatus.OPEN;
            case NOT_YET_OPEN, PRICING_NOT_LOCKED -> PublicCampController.PublicRegistrationStatus.NOT_YET_OPEN;
            case PAUSED -> PublicCampController.PublicRegistrationStatus.PAUSED;
            case CLOSED, CLOSED_PERMANENTLY -> PublicCampController.PublicRegistrationStatus.CLOSED;
        };
        return new PublicCampController.PublicCampView(
                s.getEventName(),
                campDateRepository.findAllByOrderBySortOrderAsc().stream().map(CampDate::getCampDate).toList(),
                campNightRepository.findAllByOrderBySortOrderAsc().stream().map(CampNight::getNightDate).toList(),
                toZoned(s.getRegistrationOpensAt()),
                toZoned(s.getRegistrationClosesAt().minus(CLOSING_MINUTE)),
                status,
                state.isOpen(),
                s.getPublicHelpPhone(),
                s.getPublicHelpEmail(),
                s.getTermsVersion(),
                published != null ? published.getChildMaxAge() : 12,
                holdDuration.toMinutes(),
                java.util.List.of("en", "ta"),
                "INR");
    }

    @Transactional(readOnly = true)
    public RegistrationState currentState() {
        CampSettings s = settingsRepository.getSingleton();
        return RegistrationState.evaluate(s.getRegistrationMode(), s.getRegistrationOpensAt(), s.getRegistrationClosesAt(),
                pricingRepository.existsByStatus(PricingVersion.Status.LOCKED), clock.instant());
    }

    @Transactional
    public CampSettingsView updateEventDetails(UpdateEventSettingsRequest req) {
        Long adminId = CurrentAdmin.require().id();
        CampSettings s = lockAndCheckVersion(req.version());
        Map<String, Object> before = s.auditSnapshot();
        s.updateEventDetails(req.eventName().trim(), blankToNull(req.publicHelpPhone()), blankToNull(req.publicHelpEmail()),
                blankToNull(req.termsVersion()), adminId);
        return saveAndAudit(s, AuditAction.EVENT_SETTINGS_CHANGED, null, before);
    }

    @Transactional
    public CampSettingsView updateRegistrationWindow(UpdateRegistrationWindowRequest req) {
        Long adminId = CurrentAdmin.require().id();
        CampSettings s = lockAndCheckVersion(req.version());
        rejectIfPermanentlyClosed(s);
        Instant opensAt = req.opensAt().atZone(businessZone).toInstant();
        Instant closesAt = closingMinuteToExclusive(req.closesAt());
        if (!closesAt.isAfter(opensAt)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, null,
                    Map.of("closesAt", "must not be before the opening time"));
        }
        Map<String, Object> before = s.auditSnapshot();
        s.changeWindow(opensAt, closesAt, adminId);
        return saveAndAudit(s, AuditAction.REGISTRATION_WINDOW_CHANGED, req.reason().trim(), before);
    }

    @Transactional
    public CampSettingsView pause(RegistrationModeRequest req) {
        return transition(req.version(), CampSettings.RegistrationMode.SCHEDULED, CampSettings.RegistrationMode.PAUSED,
                req.reason());
    }

    /** Reopens a paused or permanently closed registration (A6, approved 22 Dec 2026: reopen through the UI). */
    @Transactional
    public CampSettingsView reopen(RegistrationModeRequest req) {
        Long adminId = CurrentAdmin.require().id();
        CampSettings s = lockAndCheckVersion(req.version());
        if (s.getRegistrationMode() == CampSettings.RegistrationMode.SCHEDULED) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "Registration is already scheduled.");
        }
        Map<String, Object> before = s.auditSnapshot();
        s.changeMode(CampSettings.RegistrationMode.SCHEDULED, req.reason().trim(), adminId);
        return saveAndAudit(s, AuditAction.REGISTRATION_MODE_CHANGED, req.reason().trim(), before);
    }

    @Transactional
    public CampSettingsView closePermanently(ClosePermanentlyRequest req) {
        Long adminId = CurrentAdmin.require().id();
        CampSettings s = lockAndCheckVersion(req.version());
        rejectIfPermanentlyClosed(s);
        Map<String, Object> before = s.auditSnapshot();
        s.changeMode(CampSettings.RegistrationMode.CLOSED_PERMANENTLY, req.reason().trim(), adminId);
        return saveAndAudit(s, AuditAction.REGISTRATION_MODE_CHANGED, req.reason().trim(), before);
    }

    private CampSettingsView transition(Integer version, CampSettings.RegistrationMode from,
            CampSettings.RegistrationMode to, String reason) {
        Long adminId = CurrentAdmin.require().id();
        CampSettings s = lockAndCheckVersion(version);
        rejectIfPermanentlyClosed(s);
        if (s.getRegistrationMode() != from) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION,
                    "Registration is already " + s.getRegistrationMode().name().toLowerCase() + ".");
        }
        Map<String, Object> before = s.auditSnapshot();
        s.changeMode(to, reason.trim(), adminId);
        return saveAndAudit(s, AuditAction.REGISTRATION_MODE_CHANGED, reason.trim(), before);
    }

    private CampSettings lockAndCheckVersion(Integer clientVersion) {
        CampSettings s = settingsRepository.findSingletonForUpdate()
                .orElseThrow(() -> new IllegalStateException("camp_settings row missing"));
        if (clientVersion == null || s.getVersion() != clientVersion) {
            throw new BusinessException(ErrorCode.CONCURRENT_MODIFICATION);
        }
        return s;
    }

    private static void rejectIfPermanentlyClosed(CampSettings s) {
        if (s.isPermanentlyClosed()) {
            throw new BusinessException(ErrorCode.REGISTRATION_PERMANENTLY_CLOSED);
        }
    }

    private CampSettingsView saveAndAudit(CampSettings s, String action, String reason, Map<String, Object> before) {
        CampSettings saved = settingsRepository.saveAndFlush(s);
        auditService.recordAdmin(action, ENTITY, (long) CampSettings.SINGLETON_ID, reason, before, saved.auditSnapshot());
        return toView(saved);
    }

    private CampSettingsView toView(CampSettings s) {
        boolean pricingLocked = pricingRepository.existsByStatus(PricingVersion.Status.LOCKED);
        return new CampSettingsView(
                s.getEventName(),
                toZoned(s.getRegistrationOpensAt()),
                toZoned(s.getRegistrationClosesAt().minus(CLOSING_MINUTE)),
                toZoned(s.getRegistrationClosesAt()),
                s.getRegistrationMode(),
                s.getModeReason(),
                RegistrationState.evaluate(s.getRegistrationMode(), s.getRegistrationOpensAt(),
                        s.getRegistrationClosesAt(), pricingLocked, clock.instant()),
                pricingLocked,
                s.getPublicHelpPhone(),
                s.getPublicHelpEmail(),
                s.getTermsVersion(),
                businessZone.getId(),
                campDateRepository.findAllByOrderBySortOrderAsc().stream().map(CampDate::getCampDate).toList(),
                campNightRepository.findAllByOrderBySortOrderAsc().stream().map(CampNight::getNightDate).toList(),
                toZoned(s.getUpdatedAt()),
                s.getUpdatedBy(),
                s.getVersion());
    }

    /** A7: "closes at HH:mm" accepts submissions through HH:mm:59.999, stored as the exclusive next minute. */
    Instant closingMinuteToExclusive(java.time.LocalDateTime closingMinute) {
        return closingMinute.truncatedTo(java.time.temporal.ChronoUnit.MINUTES).plus(CLOSING_MINUTE)
                .atZone(businessZone).toInstant();
    }

    private OffsetDateTime toZoned(Instant instant) {
        return instant == null ? null : instant.atZone(businessZone).toOffsetDateTime();
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }
}
