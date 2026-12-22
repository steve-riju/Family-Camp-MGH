package com.family.camp.payment;

import java.util.List;
import java.util.Map;

/**
 * Network calls to Razorpay. Field names follow the Razorpay Orders/Payments API (amounts in paise). Every
 * failure (network, timeout, non-2xx, unparsable body) is a {@link PaymentProviderException}.
 */
public interface RazorpayGateway {

    /** POST /orders; returns the provider order id. Notes must hold opaque references only (docs/08 §4). */
    String createOrder(long amountPaise, String currency, String receipt, Map<String, String> notes);

    /** GET /payments/{id}. */
    ProviderPayment fetchPayment(String paymentId);

    /** GET /orders/{id}/payments. */
    List<ProviderPayment> fetchOrderPayments(String orderId);

    /** Razorpay payment entity, reduced to the fields the backend uses (no instrument details). */
    record ProviderPayment(String id, String orderId, String status, long amount, String currency, String method,
            String errorCode, String errorDescription) {
    }

    class PaymentProviderException extends RuntimeException {
        public PaymentProviderException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
