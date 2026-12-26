package com.family.camp.booking;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import com.family.camp.inventory.AccommodationType;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/** D9 admin edits and cancellations (docs/10 §4.2): preview first, then apply with the version read. */
public final class BookingChangeDtos {

    private BookingChangeDtos() {
    }

    /**
     * The full revised booking. Every active participant must be listed (participantId set); a participant
     * without an id is added. Removing someone is a cancellation, not an edit. reason is required to apply.
     * Contact: leave primaryMobile, additionalMobile and email all null to keep them; otherwise all three are the
     * new values (additionalMobile null then removes it).
     */
    public record EditRequest(
            @NotNull Integer version,
            @Size(max = 1000) String reason,
            @Size(max = 20) String primaryMobile,
            @Size(max = 20) String additionalMobile,
            @Size(max = 254) @Email String email,
            @NotEmpty @Valid List<@NotNull ParticipantEdit> participants,
            /** V13: null = keep the booking's current choice; true = full accommodation amount without subsidy. */
            Boolean subsidyOptOut,
            /** V13: null = keep the current gift; otherwise the corrected gift in paise (0 = none). */
            @PositiveOrZero Long giftPaise) {
    }

    public record ParticipantEdit(
            Long participantId,
            @NotBlank @Size(max = 100) String fullName,
            @NotNull @Min(0) @Max(120) Integer age,
            @NotNull Gender gender,
            @NotBlank @Size(max = 150) String churchName,
            @NotBlank @Size(max = 100) String place,
            @NotEmpty List<@NotNull LocalDate> attendanceDates,
            AccommodationType accommodationType,
            Gender matDormitory,
            List<@NotNull LocalDate> accommodationNights,
            @Size(max = 500) String accommodationPreference) {
    }

    /** participantIds empty = cancel the whole booking. reason is required to apply. */
    public record CancelRequest(
            @NotNull Integer version,
            @Size(max = 1000) String reason,
            List<@NotNull Long> participantIds) {
    }

    /**
     * What the change would do. settlement: NOT_REQUIRED, PENDING_COLLECTION (difference &gt; 0) or PENDING_REFUND
     * (difference &lt; 0). unavailable lists nights that cannot be provided; canApply is false while it is not empty.
     */
    public record ChangePreview(
            long previousPayable,
            long revisedPayable,
            long difference,
            String settlement,
            List<String> changes,
            List<String> roomsReleased,
            List<String> unavailable,
            boolean canApply) {
    }

    public record ChangeResult(long modificationId, long difference, String settlement, ChangePreview preview) {
    }

    public record WaiveRequest(@NotNull Integer version, @NotBlank @Size(max = 500) String reason) {
    }

    /** A recorded difference (D9) and what is still outstanding after linked refunds or collections. */
    public record ModificationView(
            long id,
            String type,
            String reason,
            long previousPayable,
            long revisedPayable,
            long difference,
            String settlementStatus,
            long outstanding,
            String settlementNote,
            String modifiedBy,
            OffsetDateTime createdAt,
            OffsetDateTime settledAt,
            int version) {
    }
}
