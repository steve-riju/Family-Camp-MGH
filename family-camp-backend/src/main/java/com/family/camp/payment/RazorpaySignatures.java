package com.family.camp.payment;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import org.springframework.stereotype.Component;

import com.family.camp.config.AppProperties;

/**
 * Razorpay HMAC-SHA256 signatures (hex): checkout = HMAC(order_id + "|" + payment_id, key secret);
 * webhook = HMAC(raw body, webhook secret). Constant-time comparison; an unset secret never verifies.
 */
@Component
public class RazorpaySignatures {

    private final AppProperties.Razorpay config;

    public RazorpaySignatures(AppProperties props) {
        this.config = props.razorpay();
    }

    public boolean checkoutValid(String orderId, String paymentId, String signature) {
        return matches(config.keySecret(), (orderId + "|" + paymentId).getBytes(StandardCharsets.UTF_8), signature);
    }

    public boolean webhookValid(byte[] rawBody, String signature) {
        return matches(config.webhookSecret(), rawBody, signature);
    }

    public boolean webhookConfigured() {
        return !config.webhookSecret().isEmpty();
    }

    static String hmacHex(String secret, byte[] data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(secret.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(data));
        } catch (Exception e) {
            throw new IllegalStateException("HMAC-SHA256 unavailable", e);
        }
    }

    private static boolean matches(String secret, byte[] data, String signature) {
        if (secret.isEmpty() || signature == null || signature.isBlank()) {
            return false;
        }
        return MessageDigest.isEqual(hmacHex(secret, data).getBytes(StandardCharsets.US_ASCII),
                signature.trim().toLowerCase().getBytes(StandardCharsets.US_ASCII));
    }
}
