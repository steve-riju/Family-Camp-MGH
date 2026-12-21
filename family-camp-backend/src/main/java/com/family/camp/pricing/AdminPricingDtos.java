package com.family.camp.pricing;

import java.time.OffsetDateTime;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;

/** Admin pricing DTOs. All money is integer paise. */
public final class AdminPricingDtos {

    /** Input sanity bound (₹1 crore) that keeps arithmetic far from overflow; not a business rule. */
    static final long MAX_PAISE = 1_000_000_000L;

    private AdminPricingDtos() {
    }

    public record PricingView(
            Long id,
            String versionLabel,
            PricingVersion.Status status,
            boolean locked,
            int childMaxAge,
            long adultRegistrationFeePaise,
            long childRegistrationFeePaise,
            long bedGrossPerNightPaise,
            long bedSubsidyPerNightPaise,
            long bedNetPerNightPaise,
            long matGrossPerNightPaise,
            long matSubsidyPerNightPaise,
            long matNetPerNightPaise,
            OffsetDateTime lockedAt,
            Long lockedBy,
            int version) {
    }

    public record UpdateDraftPricingRequest(
            @NotNull @PositiveOrZero @Max(MAX_PAISE) Long adultRegistrationFeePaise,
            @NotNull @PositiveOrZero @Max(MAX_PAISE) Long childRegistrationFeePaise,
            @NotNull @PositiveOrZero @Max(MAX_PAISE) Long bedGrossPerNightPaise,
            @NotNull @PositiveOrZero @Max(MAX_PAISE) Long bedSubsidyPerNightPaise,
            @NotNull @PositiveOrZero @Max(MAX_PAISE) Long matGrossPerNightPaise,
            @NotNull @PositiveOrZero @Max(MAX_PAISE) Long matSubsidyPerNightPaise,
            @NotNull Integer version) {
    }

    public record PublishLockRequest(
            @NotNull Integer version,
            @NotNull @AssertTrue(message = "must be confirmed") Boolean confirm) {
    }
}
