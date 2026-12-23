package com.family.camp.security;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

import org.springframework.stereotype.Component;

import com.family.camp.config.AppProperties;

import jakarta.servlet.http.HttpSession;

/**
 * Admin inactivity rule (backend-authoritative). The session records the time of the last meaningful admin
 * request. After {@code sessionIdleTimeout} without one, ordinary admin calls are refused with
 * ADMIN_SESSION_IDLE and only "extend" (or logout) is accepted; after a further {@code sessionIdleGrace}
 * the session is destroyed. Reloading the portal therefore cannot silently restart the window.
 */
@Component
public class AdminSessionPolicy {

    public static final String LAST_ACTIVITY = "fc.admin.lastActivity";

    public enum State { ACTIVE, IDLE_WARNING, EXPIRED }

    public record Snapshot(State state, Instant warningAt, Instant expiresAt, Instant serverTime) {
    }

    private final Duration idleTimeout;
    private final Duration grace;
    private final Clock clock;

    public AdminSessionPolicy(AppProperties props, Clock clock) {
        this.idleTimeout = props.security().sessionIdleTimeout();
        this.grace = props.security().sessionIdleGrace();
        this.clock = clock;
    }

    public Duration idleTimeout() {
        return idleTimeout;
    }

    public Duration grace() {
        return grace;
    }

    public Snapshot snapshot(HttpSession session) {
        Instant now = clock.instant();
        Instant last = lastActivity(session, now);
        Instant warningAt = last.plus(idleTimeout);
        Instant expiresAt = warningAt.plus(grace);
        State state = !now.isBefore(expiresAt) ? State.EXPIRED
                : !now.isBefore(warningAt) ? State.IDLE_WARNING : State.ACTIVE;
        return new Snapshot(state, warningAt, expiresAt, now);
    }

    public void touch(HttpSession session) {
        session.setAttribute(LAST_ACTIVITY, clock.instant().toEpochMilli());
    }

    private static Instant lastActivity(HttpSession session, Instant now) {
        if (session.getAttribute(LAST_ACTIVITY) instanceof Long millis) {
            return Instant.ofEpochMilli(millis);
        }
        session.setAttribute(LAST_ACTIVITY, now.toEpochMilli()); // session opened before this rule existed
        return now;
    }
}
