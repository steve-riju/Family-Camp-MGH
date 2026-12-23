package com.family.camp.admin;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.family.camp.admin.AdminAccountDtos.AdminAccount;
import com.family.camp.admin.AdminAccountDtos.ChangePasswordRequest;
import com.family.camp.admin.AdminAccountDtos.CreateAdminRequest;
import com.family.camp.audit.AuditAction;
import com.family.camp.audit.AuditService;
import com.family.camp.audit.SecurityEvent;
import com.family.camp.audit.SecurityEventService;
import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;
import com.family.camp.config.AppProperties;
import com.family.camp.security.AdminPrincipal;
import com.family.camp.security.CurrentAdmin;

/**
 * Admin accounts (one ADMIN role, D14).
 * <ul>
 * <li>New admins get the shared initial password from BOOTSTRAP_ADMIN_PASSWORD, hashed here; the value never
 * leaves the server. Changing it is recommended (banner) but not forced, as requested.</li>
 * <li>"Remove" disables the account (status DISABLED); rows stay because audit, payment and allocation records
 * reference them. Sessions of a disabled admin are refused on their next request (AdminSessionFilter).</li>
 * <li>An admin cannot disable themselves, and the last active admin cannot be disabled.</li>
 * </ul>
 */
@Service
public class AdminAccountService {

    private final AdminUserRepository repository;
    private final PasswordEncoder passwordEncoder;
    private final AuditService audit;
    private final SecurityEventService securityEvents;
    private final AppProperties props;
    private final Clock clock;

    public AdminAccountService(AdminUserRepository repository, PasswordEncoder passwordEncoder, AuditService audit,
            SecurityEventService securityEvents, AppProperties props, Clock clock) {
        this.repository = repository;
        this.passwordEncoder = passwordEncoder;
        this.audit = audit;
        this.securityEvents = securityEvents;
        this.props = props;
        this.clock = clock;
    }

    /** True while the stored hash still matches the shared initial password (BCrypt check, server-side only). */
    public boolean usesInitialPassword(AdminUser admin) {
        AppProperties.BootstrapAdmin initial = props.bootstrapAdmin();
        return initial.hasInitialPassword() && passwordEncoder.matches(initial.password(), admin.getPasswordHash());
    }

    @Transactional(readOnly = true)
    public List<AdminAccount> list() {
        Long me = CurrentAdmin.require().id();
        return repository.findAllByOrderByStatusAscDisplayNameAsc().stream().map(a -> toDto(a, me)).toList();
    }

    @Transactional
    public AdminAccount create(CreateAdminRequest request) {
        AppProperties.BootstrapAdmin initial = props.bootstrapAdmin();
        if (!initial.hasInitialPassword() || initial.password().length() < AdminAccountDtos.MIN_PASSWORD) {
            throw new BusinessException(ErrorCode.ADMIN_INITIAL_PASSWORD_NOT_CONFIGURED);
        }
        String username = request.username().trim();
        if (repository.existsByUsername(username)) { // unique key is case-insensitive (ai_ci collation)
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Please correct the highlighted fields.",
                    Map.of("username", "This username is already in use"));
        }
        AdminUser admin = new AdminUser(username, request.displayName().trim(),
                passwordEncoder.encode(initial.password()), clock.instant());
        String email = request.email() == null || request.email().isBlank() ? null : request.email().trim();
        admin.setEmail(email);
        admin = repository.saveAndFlush(admin);
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("username", admin.getUsername());
        after.put("displayName", admin.getDisplayName());
        after.put("email", email);
        after.put("status", admin.getStatus().name());
        audit.recordAdmin(AuditAction.ADMIN_CREATED, "admin_user", admin.getId(), "initial shared password", null, after);
        return toDto(admin, CurrentAdmin.require().id(), true);
    }

    @Transactional
    public AdminAccount disable(Long id, int version, String reason) {
        AdminPrincipal me = CurrentAdmin.require();
        if (id.equals(me.id())) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "You cannot remove your own account.");
        }
        List<AdminUser> active = repository.findActiveForUpdate();
        AdminUser target = repository.findById(id).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        if (target.getVersion() != version) {
            throw new BusinessException(ErrorCode.CONCURRENT_MODIFICATION);
        }
        if (!target.isActive()) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "This administrator is already removed.");
        }
        if (active.size() <= 1) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "The last active administrator cannot be removed.");
        }
        target.disable();
        repository.flush();
        String why = reason == null || reason.isBlank() ? null : reason.trim();
        audit.recordAdmin(AuditAction.ADMIN_DISABLED, "admin_user", target.getId(), why,
                Map.of("username", target.getUsername(), "status", "ACTIVE"),
                Map.of("username", target.getUsername(), "status", "DISABLED"));
        return toDto(target, me.id(), false);
    }

    /** Outcome without throwing, so a wrong current password still commits the failure counter. */
    public record ChangeOutcome(AdminPrincipal principal, Map<String, String> fieldErrors, boolean lockedNow) {
    }

    @Transactional
    public ChangeOutcome changePassword(ChangePasswordRequest request) {
        AdminPrincipal me = CurrentAdmin.require();
        Map<String, String> errors = new LinkedHashMap<>();
        if (!request.newPassword().equals(request.confirmPassword())) {
            errors.put("confirmPassword", "The new passwords do not match");
            return new ChangeOutcome(null, errors, false);
        }
        AdminUser admin = repository.findByIdForUpdate(me.id())
                .orElseThrow(() -> new BusinessException(ErrorCode.ADMIN_SESSION_REVOKED));
        Instant now = clock.instant();
        if (!passwordEncoder.matches(request.currentPassword(), admin.getPasswordHash())) {
            boolean lockedNow = admin.recordFailedLogin(now, props.security().maxFailedLogins(),
                    props.security().lockoutDuration());
            securityEvents.record(SecurityEvent.Type.ADMIN_LOGIN_FAILED, admin.getUsername(),
                    "password change: wrong current password");
            if (lockedNow) {
                securityEvents.record(SecurityEvent.Type.ADMIN_ACCOUNT_LOCKED, admin.getUsername(), "password change");
            }
            errors.put("currentPassword", "The current password is incorrect");
            return new ChangeOutcome(null, errors, lockedNow);
        }
        if (request.newPassword().equals(request.currentPassword())) {
            errors.put("newPassword", "Choose a password different from your current one");
        } else if (props.bootstrapAdmin().hasInitialPassword()
                && request.newPassword().equals(props.bootstrapAdmin().password())) {
            errors.put("newPassword", "Choose a password different from the shared initial password");
        }
        if (!errors.isEmpty()) {
            return new ChangeOutcome(null, errors, false);
        }
        admin.changePassword(passwordEncoder.encode(request.newPassword()), now);
        repository.flush();
        audit.recordAdmin(AuditAction.ADMIN_PASSWORD_CHANGED, "admin_user", admin.getId(), null, null,
                Map.of("username", admin.getUsername()));
        return new ChangeOutcome(new AdminPrincipal(admin.getId(), admin.getUsername(), admin.getDisplayName(),
                admin.getPasswordChangedAt(), false), Map.of(), false);
    }

    /** Outcome of a password re-check (step-up) before a sensitive action such as a database backup. */
    public record VerifyOutcome(boolean verified, boolean lockedNow) {
    }

    /**
     * Re-checks the signed-in admin's own password. A wrong password counts towards the same lockout as a failed
     * login (and is recorded as a security event); this returns instead of throwing so that counter commits.
     */
    @Transactional
    public VerifyOutcome verifyOwnPassword(String password, String purpose) {
        AdminPrincipal me = CurrentAdmin.require();
        AdminUser admin = repository.findByIdForUpdate(me.id())
                .orElseThrow(() -> new BusinessException(ErrorCode.ADMIN_SESSION_REVOKED));
        if (password != null && passwordEncoder.matches(password, admin.getPasswordHash())) {
            return new VerifyOutcome(true, false);
        }
        boolean lockedNow = admin.recordFailedLogin(clock.instant(), props.security().maxFailedLogins(),
                props.security().lockoutDuration());
        securityEvents.record(SecurityEvent.Type.ADMIN_LOGIN_FAILED, admin.getUsername(), purpose + ": wrong password");
        if (lockedNow) {
            securityEvents.record(SecurityEvent.Type.ADMIN_ACCOUNT_LOCKED, admin.getUsername(), purpose);
        }
        return new VerifyOutcome(false, lockedNow);
    }

    private AdminAccount toDto(AdminUser a, Long me) {
        return toDto(a, me, a.isActive() && usesInitialPassword(a));
    }

    private AdminAccount toDto(AdminUser a, Long me, boolean initial) {
        return new AdminAccount(a.getId(), a.getUsername(), a.getDisplayName(), a.getEmail(), a.getStatus().name(),
                initial, a.getId().equals(me), ist(a.getLastLoginAt()), ist(a.getCreatedAt()), a.getVersion());
    }

    /** IST offset date-time, as every admin API sends times (the portal formats them without the browser zone). */
    private OffsetDateTime ist(Instant t) {
        return t == null ? null : t.atZone(props.businessZone()).toOffsetDateTime();
    }
}
