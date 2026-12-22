package com.family.camp.payment;

import org.springframework.stereotype.Service;

import com.family.camp.booking.Booking;
import com.family.camp.booking.BookingRepository;
import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;
import com.family.camp.payment.PaymentApplicationService.Outcome;
import com.family.camp.payment.PaymentTransaction.ApplicationResult;
import com.family.camp.payment.PaymentTransaction.VerifiedVia;
import com.family.camp.payment.PublicPaymentDtos.VerificationResult;
import com.family.camp.payment.PublicPaymentDtos.VerificationView;
import com.family.camp.payment.PublicPaymentDtos.VerifyRequest;
import com.family.camp.payment.RazorpayGateway.PaymentProviderException;

/**
 * docs/08 §5: the browser callback is only a signal. The order must belong to the booking, the checkout
 * signature must verify with the key secret, and the payment state comes from Razorpay itself.
 */
@Service
public class PaymentVerificationService {

    private final PaymentOrderRepository orders;
    private final BookingRepository bookings;
    private final RazorpaySignatures signatures;
    private final RazorpayGateway gateway;
    private final PaymentApplicationService application;

    public PaymentVerificationService(PaymentOrderRepository orders, BookingRepository bookings,
            RazorpaySignatures signatures, RazorpayGateway gateway, PaymentApplicationService application) {
        this.orders = orders;
        this.bookings = bookings;
        this.signatures = signatures;
        this.gateway = gateway;
        this.application = application;
    }

    public VerificationView verify(VerifyRequest req) {
        Long bookingId = orders.findIdByProviderOrderId(req.razorpayOrderId()).flatMap(orders::findBookingId).orElse(null);
        boolean belongs = bookingId != null
                && bookings.findById(bookingId).map(Booking::getPublicReference).filter(req.bookingReference()::equals).isPresent();
        if (!belongs || !signatures.checkoutValid(req.razorpayOrderId(), req.razorpayPaymentId(), req.razorpaySignature())) {
            throw new BusinessException(ErrorCode.PAYMENT_AMOUNT_MISMATCH, "The payment could not be verified for this booking.");
        }
        RazorpayGateway.ProviderPayment payment;
        try {
            payment = gateway.fetchPayment(req.razorpayPaymentId());
        } catch (PaymentProviderException e) {
            // The webhook and reconciliation will still apply the payment.
            throw new BusinessException(ErrorCode.PAYMENT_PROVIDER_UNAVAILABLE);
        }
        if (!req.razorpayOrderId().equals(payment.orderId())) {
            throw new BusinessException(ErrorCode.PAYMENT_AMOUNT_MISMATCH, "The payment does not belong to this order.");
        }
        Outcome outcome = application.apply(PaymentApplicationService.evidenceOf(payment, VerifiedVia.CHECKOUT_CALLBACK, true));
        if (!outcome.matched()) {
            throw new BusinessException(ErrorCode.PAYMENT_AMOUNT_MISMATCH, "The payment could not be verified for this booking.");
        }
        return new VerificationView(outcome.bookingReference(), outcome.bookingStatus(), outcome.paymentStatus(),
                publicResult(outcome));
    }

    static VerificationResult publicResult(Outcome o) {
        if (o.bookingStatus() == Booking.Status.CONFIRMED) {
            return VerificationResult.CONFIRMED;
        }
        if (o.bookingStatus() == Booking.Status.PAYMENT_REVIEW || o.result() == ApplicationResult.AMOUNT_MISMATCH
                || o.result() == ApplicationResult.CANCELLED_BOOKING) {
            return VerificationResult.PAYMENT_REVIEW; // "payment received – under review" (A11)
        }
        if (o.transactionStatus() == PaymentTransaction.Status.FAILED) {
            return VerificationResult.PAYMENT_FAILED;
        }
        return VerificationResult.PAYMENT_PENDING;
    }
}
