package com.family.camp.settings;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Request/response DTOs for admin event and registration settings. Times are shown and entered in IST. */
public final class AdminSettingsDtos {

    private AdminSettingsDtos() {
    }

    public record CampSettingsView(
            String eventName,
            OffsetDateTime registrationOpensAt,
            /** Closing minute as the admin sees it (A7): submissions accepted until HH:mm:59.999 IST. */
            OffsetDateTime registrationClosesAt,
            /** Stored exclusive instant = closing minute + 1 minute (registration open strictly before it). */
            OffsetDateTime registrationClosesAtExclusive,
            CampSettings.RegistrationMode registrationMode,
            String modeReason,
            RegistrationState registrationState,
            boolean pricingLocked,
            String publicHelpPhone,
            String publicHelpEmail,
            String termsVersion,
            String businessZone,
            List<LocalDate> campDates,
            List<LocalDate> accommodationNights,
            OffsetDateTime updatedAt,
            Long updatedBy,
            int version) {
    }

    public record UpdateEventSettingsRequest(
            @NotBlank @Size(max = 100) String eventName,
            @Size(max = 20) @Pattern(regexp = "^[0-9+()\\- ]*$", message = "must contain only digits, spaces and + - ( )") String publicHelpPhone,
            @Size(max = 254) @Email String publicHelpEmail,
            @Size(max = 32) String termsVersion,
            @NotNull Integer version) {
    }

    /**
     * Local date-times in the business zone (IST). closesAt is the closing minute (A7): e.g. 2027-01-15T23:59
     * accepts submissions up to 23:59:59.999 and is stored as the exclusive instant 16 Jan 00:00 IST.
     */
    public record UpdateRegistrationWindowRequest(
            @NotNull LocalDateTime opensAt,
            @NotNull LocalDateTime closesAt,
            @NotBlank @Size(max = 500) String reason,
            @NotNull Integer version) {
    }

    public record RegistrationModeRequest(
            @NotBlank @Size(max = 500) String reason,
            @NotNull Integer version) {
    }

    public record ClosePermanentlyRequest(
            @NotBlank @Size(max = 500) String reason,
            @NotNull Integer version,
            @NotNull @AssertTrue(message = "must be confirmed") Boolean confirm) {
    }
}
