package com.family.camp.gift;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Standalone gift offerings (V14), bound from {@code app.gift-offering.*}.
 *
 * @param receiptPrefix receipt number prefix (approved format GIFT27-XXXXXX)
 * @param maxPaise      technical ceiling for one offering (typo/overflow guard, not a business limit; default ₹1 crore)
 * @param expireAfter   an unpaid offering with no payment activity is marked EXPIRED after this (default 48 hours);
 *                      a payment that still arrives later is applied normally
 */
@ConfigurationProperties(prefix = "app.gift-offering")
public record GiftOfferingProperties(String receiptPrefix, long maxPaise, Duration expireAfter) {

    /** Razorpay's minimum order amount (₹1). */
    public static final long MIN_PAISE = 100;

    public GiftOfferingProperties {
        if (receiptPrefix == null || receiptPrefix.isBlank()) {
            receiptPrefix = "GIFT27";
        }
        if (maxPaise <= 0) {
            maxPaise = 1_000_000_000L; // ₹1,00,00,000
        }
        if (expireAfter == null || expireAfter.isNegative() || expireAfter.isZero()) {
            expireAfter = Duration.ofHours(48);
        }
    }
}
