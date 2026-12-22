package com.family.camp.booking;

import java.time.LocalDate;
import java.util.List;

import com.family.camp.inventory.AccommodationPool;
import com.family.camp.inventory.AccommodationType;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Public booking request/quote DTOs. Money in the responses is integer paise and always calculated by the
 * backend; the client never submits amounts.
 */
public final class PublicBookingDtos {

    private PublicBookingDtos() {
    }

    /** Contact + participants, shared by the quote and booking-creation endpoints. */
    public record BookingDetails(
            @NotBlank @Size(max = 20) String primaryMobile,
            @NotBlank @Size(max = 20) String confirmMobile,
            @Size(max = 20) String additionalMobile,
            @Size(max = 254) @Email String email,
            @Size(max = 2) String preferredLanguage,
            @NotEmpty @Valid List<@NotNull ParticipantRequest> participants,
            /** FR-PUB-10: required (true) when creating a booking; ignored by quotes. */
            Boolean termsAccepted) {
    }

    /** docs/10 §3.4 response. The key id is public by design; secrets never leave the server. */
    public record CheckoutView(
            String bookingReference,
            Booking.Status bookingStatus,
            Booking.PaymentStatus paymentStatus,
            java.time.OffsetDateTime inventoryHoldExpiresAt,
            long amount,
            String currency,
            RazorpayCheckout razorpay) {
    }

    public record RazorpayCheckout(String keyId, String orderId) {
    }

    /** Retry of an unpaid booking (A8/B1): reference + the registered primary mobile. */
    public record PaymentAttemptRequest(@NotBlank @Size(max = 20) String mobile) {
    }

    /**
     * One accommodation type per participant for all selected nights (approved decision 4).
     * accommodationType null = no accommodation (D8). matDormitory is required for MAT (A3).
     */
    public record ParticipantRequest(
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

    // ------------------------------------------------------------------ quote response

    public record ChargeLineView(String lineType, LocalDate nightDate, AccommodationType accommodationType,
            long gross, long subsidy, long net) {
    }

    public record ParticipantQuote(int participantIndex, AgeCategory ageCategory, long registrationFee,
            AccommodationType accommodationType, int nightCount, long accommodationGross, long accommodationSubsidy,
            long accommodationNet, long participantPayable, List<ChargeLineView> lines) {
    }

    /** Indicative only: whether the requested places are free right now (no counts are disclosed). */
    public record AvailabilityView(LocalDate nightDate, AccommodationType type, AccommodationPool pool, int requested,
            boolean available) {
    }

    public record QuoteView(String currency, long registrationTotal, long accommodationGross,
            long accommodationSubsidy, long grossTotal, long subsidyTotal, long payableTotal,
            List<ParticipantQuote> participants, List<AvailabilityView> availability, boolean allAvailable,
            String inventoryAvailability) {
    }
}
