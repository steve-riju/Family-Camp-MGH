package com.family.camp.admin;

import java.time.Clock;
import java.util.Map;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import com.family.camp.audit.AuditAction;
import com.family.camp.audit.AuditService;
import com.family.camp.config.AppProperties;

/**
 * Creates the first admin from BOOTSTRAP_ADMIN_USERNAME / BOOTSTRAP_ADMIN_PASSWORD, once, and only
 * while no admin exists (A10). Refuses weak input by failing startup. The password is never logged.
 */
@Component
public class AdminBootstrap implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(AdminBootstrap.class);
    static final Pattern USERNAME = Pattern.compile("^[A-Za-z0-9._-]{3,64}$");
    /** NIST SP 800-63B minimum; no stricter policy is specified in docs/11. */
    static final int MIN_PASSWORD_LENGTH = 8;

    private final AppProperties props;
    private final AdminUserRepository repository;
    private final PasswordEncoder passwordEncoder;
    private final AuditService auditService;
    private final TransactionTemplate transactions;
    private final Clock clock;

    public AdminBootstrap(AppProperties props, AdminUserRepository repository, PasswordEncoder passwordEncoder,
            AuditService auditService, TransactionTemplate transactions, Clock clock) {
        this.props = props;
        this.repository = repository;
        this.passwordEncoder = passwordEncoder;
        this.auditService = auditService;
        this.transactions = transactions;
        this.clock = clock;
    }

    @Override
    public void run(ApplicationArguments args) {
        bootstrap(props.bootstrapAdmin());
    }

    /** @return true if an admin was created */
    public boolean bootstrap(AppProperties.BootstrapAdmin config) {
        if (!config.configured()) {
            if (repository.count() == 0) {
                log.warn("No admin account exists and BOOTSTRAP_ADMIN_USERNAME / BOOTSTRAP_ADMIN_PASSWORD are not set."
                        + " Set them (environment or family-camp-backend/.env) and restart to create the first admin.");
            }
            return false;
        }
        Boolean created = transactions.execute(status -> {
            if (repository.count() > 0) {
                log.info("Admin bootstrap skipped: an admin already exists. Remove the BOOTSTRAP_ADMIN_* variables.");
                return false;
            }
            String username = config.username().trim();
            if (!USERNAME.matcher(username).matches()) {
                throw new IllegalStateException("BOOTSTRAP_ADMIN_USERNAME must be 3-64 characters: letters, digits, . _ -");
            }
            if (config.password().length() < MIN_PASSWORD_LENGTH) {
                throw new IllegalStateException("BOOTSTRAP_ADMIN_PASSWORD must be at least " + MIN_PASSWORD_LENGTH + " characters");
            }
            String displayName = config.displayName() == null || config.displayName().isBlank()
                    ? "Administrator" : config.displayName().trim();
            AdminUser admin = repository.save(
                    new AdminUser(username, displayName, passwordEncoder.encode(config.password()), clock.instant()));
            auditService.recordSystem(AuditAction.ADMIN_BOOTSTRAPPED, "admin_user", admin.getId(), "initial admin",
                    null, Map.of("username", username, "displayName", displayName));
            log.info("Initial admin '{}' created from bootstrap configuration.", username);
            return true;
        });
        return Boolean.TRUE.equals(created);
    }
}
