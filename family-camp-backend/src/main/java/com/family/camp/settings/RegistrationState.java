package com.family.camp.settings;

import java.time.Instant;

/**
 * Effective public registration state (docs/17 §8.1):
 * open = mode SCHEDULED AND opens_at &lt;= now &lt; closes_at AND a LOCKED pricing version exists.
 */
public enum RegistrationState {
    OPEN,
    NOT_YET_OPEN,
    CLOSED,
    PAUSED,
    CLOSED_PERMANENTLY,
    /** Inside the window and SCHEDULED, but pricing has not been locked, so it cannot open. */
    PRICING_NOT_LOCKED;

    public static RegistrationState evaluate(CampSettings.RegistrationMode mode, Instant opensAt, Instant closesAt,
            boolean pricingLocked, Instant now) {
        switch (mode) {
            case CLOSED_PERMANENTLY:
                return CLOSED_PERMANENTLY;
            case PAUSED:
                return PAUSED;
            default:
                break;
        }
        if (now.isBefore(opensAt)) {
            return NOT_YET_OPEN;
        }
        if (!now.isBefore(closesAt)) {
            return CLOSED;
        }
        return pricingLocked ? OPEN : PRICING_NOT_LOCKED;
    }

    public boolean isOpen() {
        return this == OPEN;
    }
}
