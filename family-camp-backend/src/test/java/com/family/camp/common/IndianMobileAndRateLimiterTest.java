package com.family.camp.common;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

import com.family.camp.common.ratelimit.RateLimiter;
import com.family.camp.common.validation.IndianMobile;

class IndianMobileAndRateLimiterTest {

    @Test
    void normalisesIndianMobilesOnly() {
        assertThat(IndianMobile.normalize("9876543210")).contains("+919876543210");
        assertThat(IndianMobile.normalize("+91 98765 43210")).contains("+919876543210");
        assertThat(IndianMobile.normalize("+91-98765-43210")).contains("+919876543210");
        assertThat(IndianMobile.normalize("09876543210")).contains("+919876543210");
        assertThat(IndianMobile.normalize("919876543210")).contains("+919876543210");
        assertThat(IndianMobile.normalize("(+91) 6000000000")).contains("+916000000000");
        assertThat(IndianMobile.normalize("5876543210")).isEmpty();      // must start 6-9
        assertThat(IndianMobile.normalize("987654321")).isEmpty();       // 9 digits
        assertThat(IndianMobile.normalize("+14155550123")).isEmpty();    // non-Indian
        assertThat(IndianMobile.normalize("98765abc10")).isEmpty();
        assertThat(IndianMobile.normalize(null)).isEmpty();
        assertThat(IndianMobile.mask("+919876543210")).isEqualTo("+91 ••••••3210");
    }

    @Test
    void fixedWindowLimitsAndResets() {
        AtomicLong now = new AtomicLong(Instant.parse("2026-12-26T00:00:00Z").toEpochMilli());
        Clock clock = new Clock() {
            @Override public ZoneOffset getZone() { return ZoneOffset.UTC; }
            @Override public Clock withZone(java.time.ZoneId zone) { return this; }
            @Override public Instant instant() { return Instant.ofEpochMilli(now.get()); }
        };
        RateLimiter limiter = new RateLimiter(clock);
        for (int i = 0; i < 3; i++) {
            assertThat(limiter.tryAcquire("quote", "ip1", 3, Duration.ofMinutes(1))).isTrue();
        }
        assertThat(limiter.tryAcquire("quote", "ip1", 3, Duration.ofMinutes(1))).isFalse();
        assertThat(limiter.tryAcquire("quote", "ip2", 3, Duration.ofMinutes(1))).as("separate key").isTrue();
        assertThat(limiter.tryAcquire("lookup", "ip1", 3, Duration.ofMinutes(1))).as("separate bucket").isTrue();
        now.addAndGet(60_000);
        assertThat(limiter.tryAcquire("quote", "ip1", 3, Duration.ofMinutes(1))).as("new window").isTrue();
    }
}
