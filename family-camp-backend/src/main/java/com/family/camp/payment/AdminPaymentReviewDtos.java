package com.family.camp.payment;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/** Admin payment-review queue, refunds and manual collections (D10, A9, B3, B4, A12). Money in paise. */
public final class AdminPaymentReviewDtos {

    private AdminPaymentReviewDtos() {
    }

    public record ReviewPage(List<ReviewRow> items, long total, int page, int size, long openCount) {
    }

    public record ReviewRow(
            long id,
            String reason,
            String status,
            String resolution,
            String bookingReference,
            String bookingStatus,
            String leadName,
            long amountPaise,
            String currency,
            String providerPaymentId,
            OffsetDateTime createdAt,
            OffsetDateTime resolvedAt) {
    }

    public record ReviewDetail(
            long id,
            String reason,
            String status,
            String resolution,
            String resolutionNote,
            String resolvedBy,
            OffsetDateTime createdAt,
            OffsetDateTime resolvedAt,
            int version,
            BookingSummary booking,
            PaymentInfo payment,
            List<NightNeed> accommodation,
            boolean accommodationAvailable,
            long accommodationNetPaise,
            long maxRefundPaise,
            List<String> allowedResolutions,
            List<Refund> refunds,
            Money money) {
    }

    public record BookingSummary(
            String reference,
            String bookingStatus,
            String paymentStatus,
            String leadName,
            int participants,
            long payablePaise,
            OffsetDateTime createdAt,
            OffsetDateTime confirmedAt) {
    }

    public record PaymentInfo(
            String providerPaymentId,
            String providerOrderId,
            String status,
            long amountPaise,
            String currency,
            String method,
            String verifiedVia,
            String applicationResult,
            long orderAmountPaise,
            String orderCurrency,
            OffsetDateTime capturedAt) {
    }

    /** One (night, type, pool) the booking needs, with live availability. */
    public record NightNeed(LocalDate night, String accommodationType, String pool, int needed, int available,
            boolean sufficient) {
    }

    public record Refund(
            long id,
            Long reviewCaseId,
            long amountPaise,
            String method,
            String reference,
            String status,
            String reason,
            OffsetDateTime processedAt,
            OffsetDateTime createdAt,
            int version) {
    }

    public record ManualCollectionView(
            long id,
            long amountPaise,
            String method,
            String reference,
            OffsetDateTime receivedAt,
            String note,
            String recordedBy,
            OffsetDateTime createdAt) {
    }

    /** From v_booking_financials: balance > 0 = still to collect, < 0 = to refund. */
    public record Money(long captured, long manualCollected, long refunded, long balance) {
    }

    public record ResolveRequest(
            @NotBlank String resolution,
            @NotBlank @Size(max = 1000) String note,
            @NotNull Integer version,
            @Valid RefundInput refund) {
    }

    /** processedAt is an IST local date-time; required when status is PROCESSED. */
    public record RefundInput(
            @NotNull @Positive Long amountPaise,
            @NotBlank String method,
            @Size(max = 100) String reference,
            @NotBlank String status,
            LocalDateTime processedAt) {
    }

    public record MarkRefundProcessedRequest(
            @NotNull Integer version,
            @Size(max = 100) String reference,
            @NotNull LocalDateTime processedAt,
            @NotBlank @Size(max = 1000) String reason) {
    }

    public record ManualCollectionRequest(
            @NotNull @Positive Long amountPaise,
            @NotBlank String method,
            @Size(max = 100) String reference,
            @NotNull LocalDateTime receivedAt,
            @NotBlank @Size(max = 500) String note,
            /** Optional: the recorded difference (D9) this money settles. */
            Long modificationId) {
    }

    /** A refund recorded against a recorded difference (D9); never initiated by the app. */
    public record ModificationRefundRequest(
            @NotNull Long modificationId,
            @NotNull @Valid RefundInput refund,
            @NotBlank @Size(max = 1000) String reason) {
    }
}
