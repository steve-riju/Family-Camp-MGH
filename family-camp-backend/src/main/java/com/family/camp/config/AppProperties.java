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
 * @param booking        public booking settings (hold duration A15, reference prefix)
 * @param rateLimit      public endpoint rate limits (per client IP / per mobile number)
 */
@ConfigurationProperties(prefix = "app")
public record AppProperties(ZoneId businessZone, Cors cors, Security security, BootstrapAdmin bootstrapAdmin,
        Booking booking, RateLimit rateLimit, Razorpay razorpay, Mail mail) {

    public AppProperties {
        if (businessZone == null) {
            businessZone = ZoneId.of("Asia/Kolkata");
        }
        if (cors == null) {
            cors = new Cors(List.of());
        }
        if (security == null) {
            security = new Security(null, 0, null, null, null, null);
        }
        if (bootstrapAdmin == null) {
            bootstrapAdmin = new BootstrapAdmin(null, null, null);
        }
        if (booking == null) {
            booking = new Booking(null, null, 0, 0);
        }
        if (rateLimit == null) {
            rateLimit = new RateLimit(0, 0, 0, 0);
        }
        if (razorpay == null) {
            razorpay = new Razorpay(null, null, null, null, null);
        }
        if (mail == null) {
            mail = new Mail(false, null, null);
        }
    }

    /**
     * @param holdDuration         accommodation checkout hold (A15: 5 minutes, env HOLD_DURATION)
     * @param referencePrefix      public booking reference prefix (approved format FC27-XXXXXX)
     * @param maxParticipants      request-size guard per booking (not an event capacity limit; D8)
     * @param giftMaxPaise         V13 technical ceiling for one gift offering (typo/overflow guard, not a business
     *                             limit; default ₹1 crore)
     */
    public record Booking(Duration holdDuration, String referencePrefix, int maxParticipants, long giftMaxPaise) {
        public Booking {
            if (holdDuration == null) {
                holdDuration = Duration.ofMinutes(5);
            }
            if (referencePrefix == null || referencePrefix.isBlank()) {
                referencePrefix = "FC27";
            }
            if (maxParticipants <= 0) {
                maxParticipants = 50;
            }
            if (giftMaxPaise <= 0) {
                giftMaxPaise = 1_000_000_000L; // ₹1,00,00,000
            }
        }
    }

    /**
     * Razorpay credentials come only from env (RAZORPAY_KEY_ID, RAZORPAY_KEY_SECRET, RAZORPAY_WEBHOOK_SECRET);
     * test-mode keys first (approved decision 27). The key id is public; both secrets never leave the server.
     *
     * @param timeout connect and read timeout for provider calls
     */
    public record Razorpay(String keyId, String keySecret, String webhookSecret, String baseUrl, Duration timeout) {
        public Razorpay {
            keyId = keyId == null ? "" : keyId.trim();
            keySecret = keySecret == null ? "" : keySecret.trim();
            webhookSecret = webhookSecret == null ? "" : webhookSecret.trim();
            if (baseUrl == null || baseUrl.isBlank()) {
                baseUrl = "https://api.razorpay.com/v1";
            }
            if (timeout == null) {
                timeout = Duration.ofSeconds(10);
            }
        }

        public boolean configured() {
            return !keyId.isEmpty() && !keySecret.isEmpty();
        }

        @Override
        public String toString() {
            return "Razorpay[keyId=" + keyId + ", baseUrl=" + baseUrl + "]";
        }
    }

    /**
     * Outbox email sender (D7). SMTP credentials themselves are Spring's {@code spring.mail.*} (env only).
     *
     * @param enabled  master switch (env MAIL_ENABLED, default true); sending also needs a password and sender
     * @param from     sender address (env MAIL_FROM, default MAIL_USERNAME)
     * @param fromName sender display name
     */
    public record Mail(boolean enabled, String from, String fromName) {
        public Mail {
            from = from == null ? "" : from.trim();
            fromName = fromName == null || fromName.isBlank() ? "MGH Family Camp" : fromName.trim();
        }
    }

    /**
     * Fixed-window limits per minute (lookup per number: per hour). Single-instance, in-memory.
     */
    public record RateLimit(int quotePerMinute, int bookingPerMinute, int lookupPerMinute, int lookupPerNumberPerHour) {
        public RateLimit {
            quotePerMinute = quotePerMinute <= 0 ? 30 : quotePerMinute;
            bookingPerMinute = bookingPerMinute <= 0 ? 10 : bookingPerMinute;
            lookupPerMinute = lookupPerMinute <= 0 ? 10 : lookupPerMinute;
            lookupPerNumberPerHour = lookupPerNumberPerHour <= 0 ? 20 : lookupPerNumberPerHour;
        }
    }

    /**
     * @param hashKey          secret for HMAC hashes of IPs/usernames in security events (env APP_HASH_KEY);
     *                         blank = random per start (hashes not comparable across restarts)
     * @param maxFailedLogins  consecutive failures before a temporary lock (approved: 5)
     * @param lockoutDuration  temporary lock length (approved: 15 minutes)
     * @param secureCookies    Secure flag on the CSRF cookie (false only for local http dev)
     * @param sessionIdleTimeout admin inactivity before the "session about to expire" warning (15 minutes)
     * @param sessionIdleGrace   time after the warning before the session ends (2 minutes)
     */
    public record Security(String hashKey, int maxFailedLogins, Duration lockoutDuration, Boolean secureCookies,
            Duration sessionIdleTimeout, Duration sessionIdleGrace) {
        public Security {
            if (sessionIdleTimeout == null) {
                sessionIdleTimeout = Duration.ofMinutes(15);
            }
            if (sessionIdleGrace == null) {
                sessionIdleGrace = Duration.ofMinutes(2);
            }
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

    /**
     * @param username blank = bootstrap disabled; never logged together with the password
     * @param password also the shared initial password of admins created in the portal (hashed server-side,
     *                 never sent to the browser); each admin then changes their own
     */
    public record BootstrapAdmin(String username, String password, String displayName) {
        public boolean hasInitialPassword() {
            return password != null && !password.isBlank();
        }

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
