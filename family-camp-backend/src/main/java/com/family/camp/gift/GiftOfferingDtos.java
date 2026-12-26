package com.family.camp.gift;

import java.time.OffsetDateTime;
import java.util.List;

import com.family.camp.payment.RefundRecord;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Public and admin DTOs for standalone gift offerings (V14). Entities are never exposed. */
public final class GiftOfferingDtos {

    private GiftOfferingDtos() {
    }

    // ------------------------------------------------------------------ public

    /** Amount in paise (whole number; decimals are rejected by JSON parsing). Name, mobile and email are optional. */
    public record CreateRequest(
            Long amountPaise,
            @Size(max = 100) String contributorName,
            @Size(max = 20) String contributorMobile,
            @Size(max = 254) String contributorEmail) { // format checked by the service; blank = not given
    }

    /** Receipt number + the secret access token from the receipt link. */
    public record AccessRequest(
            @NotBlank @Size(max = 16) String receiptNumber,
            @NotBlank @Size(max = 64) String accessToken,
            Boolean refresh) {
    }

    public record VerifyRequest(
            @NotBlank @Size(max = 16) String receiptNumber,
            @NotBlank @Size(max = 64) String accessToken,
            @NotBlank @Size(max = 64) String razorpayOrderId,
            @NotBlank @Size(max = 64) String razorpayPaymentId,
            @NotBlank @Size(max = 128) String razorpaySignature) {
    }

    /** SUCCESSFUL only after the backend verified a captured payment of the full amount. */
    public enum PublicStatus { PENDING, SUCCESSFUL, FAILED, NOT_COMPLETED, REFUNDED, PARTIALLY_REFUNDED }

    public record RazorpayCheckout(String keyId, String orderId) {
    }

    /** Persisted receipt details; present only when the payment is verified. */
    public record Receipt(String eventName, String receiptNumber, String contributorName, String contributorMobile,
            String contributorEmail, long amountPaise, String currency, OffsetDateTime paidAt, String paymentReference,
            long refundedPaise) {
    }

    /**
     * {@code razorpay} is present only while the offering can still be paid (pending, failed or not completed);
     * {@code receipt} only after verified success.
     */
    public record OfferingView(String receiptNumber, String accessToken, PublicStatus status, long amountPaise,
            String currency, RazorpayCheckout razorpay, Receipt receipt) {
    }

    // ------------------------------------------------------------------ admin

    public record Row(Long id, String receiptNumber, String contributorName, String contributorEmail,
            String contributorMobile, long amountPaise, long refundedPaise, String status, String paymentReference,
            OffsetDateTime paidAt, OffsetDateTime createdAt) {
    }

    public record Page(List<Row> items, int page, int size, long total, Summary summary) {
    }

    /** Totals for the current filter (only verified payments count as collected). */
    public record Summary(long successfulCount, long collectedPaise, long refundedPaise, long netPaise) {
    }

    public record PaymentRow(String providerPaymentId, String status, long amountPaise, String currency, String method,
            String firstVerifiedVia, boolean signatureVerified, String applicationResult, String errorCode,
            String errorDescription, OffsetDateTime capturedAt, OffsetDateTime failedAt, OffsetDateTime createdAt) {
    }

    public record RefundRow(Long id, long amountPaise, String method, String externalReference, String reason,
            String recordedBy, OffsetDateTime recordedAt) {
    }

    public record EmailRow(String status, int attempts, String lastError, OffsetDateTime createdAt,
            OffsetDateTime sentAt) {
    }

    public record Detail(Long id, String receiptNumber, String contributorName, String contributorEmail,
            String contributorMobile, long amountPaise, String currency, String status, String paymentStatus,
            String refundStatus, long refundedPaise, long refundablePaise, String providerOrderId,
            String providerPaymentId, String paymentMethod, String verifiedVia, OffsetDateTime paidAt,
            OffsetDateTime createdAt, OffsetDateTime updatedAt, int version, List<PaymentRow> payments,
            List<RefundRow> refunds, List<EmailRow> emails) {
    }

    public record RefundRequest(
            @NotNull Integer version,
            @NotNull Long amountPaise,
            @NotNull RefundRecord.Method method,
            @Size(max = 100) String externalReference,
            @NotBlank @Size(max = 1000) String reason) {
    }
}
