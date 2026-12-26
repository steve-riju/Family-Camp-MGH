package com.family.camp.booking;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * Admin booking search, detail and contact reveal (docs/06 §4, docs/10 §4.2). Money is integer paise; timestamps
 * are IST offsets. Mobile numbers and email are masked everywhere except the audited contact reveal.
 */
public final class AdminBookingDtos {

    private AdminBookingDtos() {
    }

    public record BookingPage(List<BookingRow> items, long total, int page, int size) {
    }

    public record BookingRow(
            String reference,
            String bookingStatus,
            String paymentStatus,
            String maskedMobile,
            String leadName,
            String leadChurch,
            String leadPlace,
            int participants,
            int adults,
            int children,
            int accommodationNights,
            long payable,
            long paid,
            boolean openReview,
            OffsetDateTime createdAt,
            OffsetDateTime confirmedAt,
            /** V13 (current revision): registration fees, accommodation after subsidy, subsidy choice/waived, gift. */
            long registration,
            long accommodationNet,
            boolean subsidyOptOut,
            long subsidyWaived,
            long gift) {
    }

    /** Marks a suspected pair as different people (D6). */
    public record DismissDuplicateRequest(
            @jakarta.validation.constraints.NotNull Long participantId,
            @jakarta.validation.constraints.NotNull Long otherParticipantId,
            @jakarta.validation.constraints.NotBlank @jakarta.validation.constraints.Size(max = 500) String reason) {
    }

    public record BookingDetail(
            String reference,
            String bookingStatus,
            String paymentStatus,
            String maskedMobile,
            String maskedAdditionalMobile,
            String maskedEmail,
            String preferredLanguage,
            String termsVersion,
            OffsetDateTime termsAcceptedAt,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt,
            OffsetDateTime confirmedAt,
            OffsetDateTime cancelledAt,
            int version,
            Totals totals,
            Financials financials,
            List<ParticipantDetail> participants,
            List<PaymentAttempt> paymentAttempts,
            List<ReviewCase> reviewCases,
            List<com.family.camp.payment.AdminPaymentReviewDtos.Refund> refunds,
            List<com.family.camp.payment.AdminPaymentReviewDtos.ManualCollectionView> manualCollections,
            List<EmailStatus> emails,
            List<BookingChangeDtos.ModificationView> modifications,
            /** D6: participants who may already be registered in another booking (warning only). */
            List<DuplicateService.Warning> duplicates,
            List<HistoryEntry> history) {
    }

    /**
     * Current price revision; {@code revision} > 1 means an admin change re-priced the booking. V13: subsidyOptOut
     * (full accommodation amount chosen), subsidyWaived, accommodationNet, gift and feesTotal (registration +
     * accommodation net, without the gift); payable = feesTotal + gift.
     */
    public record Totals(int revision, long registration, long accommodationGross, long accommodationSubsidy, long payable,
            boolean subsidyOptOut, long subsidyWaived, long accommodationNet, long gift, long feesTotal) {
    }

    /** From v_booking_financials; balance > 0 means money still owed, < 0 means refund due. */
    public record Financials(long captured, long manualCollected, long refunded, long balance) {
    }

    public record ParticipantDetail(
            long id,
            String fullName,
            int age,
            String ageCategory,
            String gender,
            String churchName,
            String place,
            String status,
            List<LocalDate> attendanceDates,
            String accommodationType,
            String matDormitory,
            String accommodationPreference,
            List<NightDetail> nights,
            Charge charge) {
    }

    /** {@code room} is "Building / Floor / Room" when allocated, null while awaiting allocation. */
    public record NightDetail(LocalDate night, String type, String pool, String status, String room) {
    }

    public record Charge(long registrationFee, long accommodationGross, long accommodationSubsidy, long accommodationNet,
            long payable, long accommodationSubsidyWaived) {
    }

    public record PaymentAttempt(
            int attemptNo,
            String orderStatus,
            String providerOrderId,
            long amount,
            OffsetDateTime createdAt,
            List<PaymentTxn> transactions) {
    }

    public record PaymentTxn(
            String providerPaymentId,
            String status,
            long amount,
            String method,
            String verifiedVia,
            String applicationResult,
            String errorCode,
            OffsetDateTime createdAt) {
    }

    public record ReviewCase(long id, String reason, String status, String resolution, String resolutionNote,
            OffsetDateTime createdAt, OffsetDateTime resolvedAt) {
    }

    /** Delivery state only; the recipient address is never returned here. */
    /** lastError is a short category message (never an address or provider payload). */
    public record EmailStatus(long id, String template, String status, int attempts, String lastError,
            OffsetDateTime createdAt, OffsetDateTime sentAt) {
    }

    public record HistoryEntry(OffsetDateTime at, String actor, String action, String reason) {
    }

    /** Audited (CONTACT_REVEALED). */
    public record ContactDetails(String primaryMobile, String additionalMobile, String email) {
    }
}
