package com.family.camp.settings;

import static com.family.camp.settings.CampSettings.RegistrationMode.CLOSED_PERMANENTLY;
import static com.family.camp.settings.CampSettings.RegistrationMode.PAUSED;
import static com.family.camp.settings.CampSettings.RegistrationMode.SCHEDULED;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;

import org.junit.jupiter.api.Test;

class RegistrationStateTest {

    static final Instant OPENS = Instant.parse("2026-12-25T18:30:00Z");   // 26 Dec 00:00 IST
    static final Instant CLOSES = Instant.parse("2027-01-15T18:30:00Z");  // 16 Jan 00:00 IST (exclusive)

    @Test
    void windowBoundariesAreInclusiveOpenExclusiveClose() {
        assertThat(RegistrationState.evaluate(SCHEDULED, OPENS, CLOSES, true, OPENS.minusMillis(1))).isEqualTo(RegistrationState.NOT_YET_OPEN);
        assertThat(RegistrationState.evaluate(SCHEDULED, OPENS, CLOSES, true, OPENS)).isEqualTo(RegistrationState.OPEN);
        assertThat(RegistrationState.evaluate(SCHEDULED, OPENS, CLOSES, true, CLOSES.minusMillis(1))).isEqualTo(RegistrationState.OPEN);
        assertThat(RegistrationState.evaluate(SCHEDULED, OPENS, CLOSES, true, CLOSES)).isEqualTo(RegistrationState.CLOSED);
    }

    @Test
    void pricingMustBeLockedToOpen() {
        assertThat(RegistrationState.evaluate(SCHEDULED, OPENS, CLOSES, false, OPENS)).isEqualTo(RegistrationState.PRICING_NOT_LOCKED);
        assertThat(RegistrationState.evaluate(SCHEDULED, OPENS, CLOSES, false, OPENS).isOpen()).isFalse();
    }

    @Test
    void modesOverrideTheWindow() {
        assertThat(RegistrationState.evaluate(PAUSED, OPENS, CLOSES, true, OPENS)).isEqualTo(RegistrationState.PAUSED);
        assertThat(RegistrationState.evaluate(CLOSED_PERMANENTLY, OPENS, CLOSES, true, OPENS)).isEqualTo(RegistrationState.CLOSED_PERMANENTLY);
    }
}
