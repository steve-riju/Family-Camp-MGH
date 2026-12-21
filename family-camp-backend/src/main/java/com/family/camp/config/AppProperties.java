package com.family.camp.config;

import java.time.Duration;
import java.time.ZoneId;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Application-level settings bound from {@code app.*} properties.
 *
 * @param businessZone zone used for camp-facing dates and registration-window checks (Asia/Kolkata)
 * @param cors         CORS settings for the Angular frontend
 * @param security     admin login and hashing settings
 * @param bootstrapAdmin one-time first-admin credentials (only used while no admin exists)
 */
@ConfigurationProperties(prefix = "app")
public record AppProperties(ZoneId businessZone, Cors cors, Security security, BootstrapAdmin bootstrapAdmin) {

    public AppProperties {
        if (businessZone == null) {
            businessZone = ZoneId.of("Asia/Kolkata");
        }
        if (cors == null) {
            cors = new Cors(List.of());
        }
        if (security == null) {
            security = new Security(null, 0, null, null);
        }
        if (bootstrapAdmin == null) {
            bootstrapAdmin = new BootstrapAdmin(null, null, null);
        }
    }

    /**
     * @param hashKey          secret for HMAC hashes of IPs/usernames in security events (env APP_HASH_KEY);
     *                         blank = random per start (hashes not comparable across restarts)
     * @param maxFailedLogins  consecutive failures before a temporary lock (approved: 5)
     * @param lockoutDuration  temporary lock length (approved: 15 minutes)
     * @param secureCookies    Secure flag on the CSRF cookie (false only for local http dev)
     */
    public record Security(String hashKey, int maxFailedLogins, Duration lockoutDuration, Boolean secureCookies) {
        public Security {
            if (secureCookies == null) {
                secureCookies = Boolean.TRUE;
            }
            if (maxFailedLogins <= 0) {
                maxFailedLogins = 5;
            }
            if (lockoutDuration == null) {
                lockoutDuration = Duration.ofMinutes(15);
            }
        }
    }

    /** @param username blank = bootstrap disabled; never logged together with the password */
    public record BootstrapAdmin(String username, String password, String displayName) {
        public boolean configured() {
            return username != null && !username.isBlank() && password != null && !password.isBlank();
        }

        @Override
        public String toString() {
            return "BootstrapAdmin[username=" + username + ", password=****]";
        }
    }

    /** @param allowedOrigins exact frontend origins; wildcards are rejected */
    public record Cors(List<String> allowedOrigins) {
        public Cors {
            allowedOrigins = allowedOrigins == null
                    ? List.of()
                    : allowedOrigins.stream().map(String::trim).filter(s -> !s.isEmpty()).toList();
            if (allowedOrigins.stream().anyMatch(o -> o.contains("*"))) {
                throw new IllegalArgumentException("Wildcard CORS origins are not permitted: " + allowedOrigins);
            }
        }
    }
}
