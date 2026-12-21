package com.family.camp.pricing;

import java.time.Clock;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.family.camp.audit.AuditAction;
import com.family.camp.audit.AuditService;
import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;
import com.family.camp.config.AppProperties;
import com.family.camp.pricing.AdminPricingDtos.PricingView;
import com.family.camp.pricing.AdminPricingDtos.PublishLockRequest;
import com.family.camp.pricing.AdminPricingDtos.UpdateDraftPricingRequest;
import com.family.camp.security.CurrentAdmin;

/**
 * Pre-launch price setup and the permanent publish-lock (docs/04, docs/06 §9, docs/10 §4.6).
 * Once LOCKED, every mutation returns PRICING_LOCKED; there is no unlock.
 */
@Service
public class PricingService {

    private static final String ENTITY = "pricing_version";

    private final PricingVersionRepository repository;
    private final AuditService auditService;
    private final ZoneId businessZone;
    private final Clock clock;

    public PricingService(PricingVersionRepository repository, AuditService auditService, AppProperties props, Clock clock) {
        this.repository = repository;
        this.auditService = auditService;
        this.businessZone = props.businessZone();
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public PricingView current() {
        return toView(findCurrent());
    }

    @Transactional
    public PricingView updateDraft(UpdateDraftPricingRequest req) {
        CurrentAdmin.require();
        PricingVersion p = lockForChange(req.version());
        Map<String, String> errors = new LinkedHashMap<>();
        if (req.bedSubsidyPerNightPaise() > req.bedGrossPerNightPaise()) {
            errors.put("bedSubsidyPerNightPaise", "must not exceed the bed gross rate");
        }
        if (req.matSubsidyPerNightPaise() > req.matGrossPerNightPaise()) {
            errors.put("matSubsidyPerNightPaise", "must not exceed the mat gross rate");
        }
        if (!errors.isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, null, errors);
        }
        Map<String, Object> before = p.auditSnapshot();
        p.updateDraftPrices(req.adultRegistrationFeePaise(), req.childRegistrationFeePaise(),
                req.bedGrossPerNightPaise(), req.bedSubsidyPerNightPaise(),
                req.matGrossPerNightPaise(), req.matSubsidyPerNightPaise());
        PricingVersion saved = repository.saveAndFlush(p);
        auditService.recordAdmin(AuditAction.PRICING_CHANGED, ENTITY, saved.getId(), null, before, saved.auditSnapshot());
        return toView(saved);
    }

    @Transactional
    public PricingView publishLock(PublishLockRequest req) {
        Long adminId = CurrentAdmin.require().id();
        PricingVersion p = lockForChange(req.version());
        Map<String, Object> before = p.auditSnapshot();
        p.lock(clock.instant(), adminId);
        PricingVersion saved = repository.saveAndFlush(p);
        auditService.recordAdmin(AuditAction.PRICING_LOCKED, ENTITY, saved.getId(), "publish and lock prices", before,
                saved.auditSnapshot());
        return toView(saved);
    }

    private PricingVersion findCurrent() {
        return repository.findCurrent().orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }

    /** Row lock, then: locked → PRICING_LOCKED (before any version check), stale version → CONCURRENT_MODIFICATION. */
    private PricingVersion lockForChange(Integer clientVersion) {
        PricingVersion p = repository.findByIdForUpdate(findCurrent().getId())
                .orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        if (p.isLocked() || repository.existsByStatus(PricingVersion.Status.LOCKED)) {
            throw new BusinessException(ErrorCode.PRICING_LOCKED);
        }
        if (clientVersion == null || p.getVersion() != clientVersion) {
            throw new BusinessException(ErrorCode.CONCURRENT_MODIFICATION);
        }
        return p;
    }

    private PricingView toView(PricingVersion p) {
        return new PricingView(p.getId(), p.getVersionLabel(), p.getStatus(), p.isLocked(), p.getChildMaxAge(),
                p.getAdultRegistrationFeePaise(), p.getChildRegistrationFeePaise(),
                p.getBedGrossPerNightPaise(), p.getBedSubsidyPerNightPaise(), p.bedNetPerNightPaise(),
                p.getMatGrossPerNightPaise(), p.getMatSubsidyPerNightPaise(), p.matNetPerNightPaise(),
                p.getLockedAt() == null ? null : p.getLockedAt().atZone(businessZone).toOffsetDateTime(),
                p.getLockedBy(), p.getVersion());
    }
}
