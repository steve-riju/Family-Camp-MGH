package com.family.camp.payment;

import com.family.camp.booking.Booking;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public final class PublicPaymentDtos {

    private PublicPaymentDtos() {
    }

    /** docs/10 §3.5: the Razorpay Checkout handler response plus our booking reference. */
    public record VerifyRequest(
            @NotBlank @Size(max = 16) String bookingReference,
            @NotBlank @Size(max = 64) String razorpayOrderId,
            @NotBlank @Size(max = 64) String razorpayPaymentId,
            @NotBlank @Size(max = 128) String razorpaySignature) {
    }

    public enum VerificationResult { CONFIRMED, PAYMENT_PENDING, PAYMENT_REVIEW, PAYMENT_FAILED }

    public record VerificationView(String bookingReference, Booking.Status bookingStatus,
            Booking.PaymentStatus paymentStatus, VerificationResult result) {
    }
}
