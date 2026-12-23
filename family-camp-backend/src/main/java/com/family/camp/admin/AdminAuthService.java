package com.family.camp.admin;

import java.time.Clock;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.family.camp.audit.SecurityEvent;
import com.family.camp.audit.SecurityEventService;
import com.family.camp.config.AppProperties;
import com.family.camp.security.AdminPrincipal;

/**
 * Admin credential check with lockout (A10): after N consecutive failures the account is locked for
 * a fixed period. Failures are recorded (and committed) without throwing inside the transaction;
 * the caller turns an empty result into one generic error, so the response never reveals whether
 * the username exists, the password was wrong or the account is locked/disabled.
 */
@Service
public class AdminAuthService {

    private final AdminUserRepository repository;
    private final PasswordEncoder passwordEncoder;
    private final SecurityEventService securityEvents;
    private final AppProperties props;
    private final Clock clock;
    private final AdminAccountService accounts;
    /** Compared against when the username does not exist, so timing does not reveal valid usernames. */
    private final String dummyHash;

    public AdminAuthService(AdminUserRepository repository, PasswordEncoder passwordEncoder,
            SecurityEventService securityEvents, AppProperties props, Clock clock, AdminAccountService accounts) {
        this.repository = repository;
        this.passwordEncoder = passwordEncoder;
        this.securityEvents = securityEvents;
        this.props = props;
        this.clock = clock;
        this.accounts = accounts;
        this.dummyHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    @Transactional
    public Optional<AdminPrincipal> authenticate(String username, String rawPassword) {
        Instant now = clock.instant();
        Optional<AdminUser> found = repository.findByUsernameForUpdate(username.trim());
        if (found.isEmpty()) {
            passwordEncoder.matches(rawPassword, dummyHash);
            securityEvents.record(SecurityEvent.Type.ADMIN_LOGIN_FAILED, username, "unknown user");
            return Optional.empty();
        }
        AdminUser admin = found.get();
        if (!admin.isActive()) {
            securityEvents.record(SecurityEvent.Type.ADMIN_LOGIN_FAILED, username, "disabled");
            return Optional.empty();
        }
        if (admin.isLockedAt(now)) {
            securityEvents.record(SecurityEvent.Type.ADMIN_LOGIN_FAILED, username, "locked");
            return Optional.empty();
        }
        if (!passwordEncoder.matches(rawPassword, admin.getPasswordHash())) {
            boolean lockedNow = admin.recordFailedLogin(now, props.security().maxFailedLogins(),
                    props.security().lockoutDuration());
            securityEvents.record(SecurityEvent.Type.ADMIN_LOGIN_FAILED, username, "bad credentials");
            if (lockedNow) {
                securityEvents.record(SecurityEvent.Type.ADMIN_ACCOUNT_LOCKED, username, null);
            }
            return Optional.empty();
        }
        admin.recordSuccessfulLogin(now);
        securityEvents.record(SecurityEvent.Type.ADMIN_LOGIN_SUCCEEDED, username, null);
        return Optional.of(new AdminPrincipal(admin.getId(), admin.getUsername(), admin.getDisplayName(),
                admin.getPasswordChangedAt(), accounts.usesInitialPassword(admin)));
    }
}
