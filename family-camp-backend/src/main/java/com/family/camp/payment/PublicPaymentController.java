package com.family.camp.payment;

import java.time.Duration;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import com.family.camp.audit.ClientIp;
import com.family.camp.common.ratelimit.RateLimiter;
import com.family.camp.common.response.ApiResponse;
import com.family.camp.config.AppProperties;
import com.family.camp.payment.PublicPaymentDtos.VerificationView;
import com.family.camp.payment.PublicPaymentDtos.VerifyRequest;
import com.family.camp.security.HashingService;

import jakarta.validation.Valid;

@RestController
public class PublicPaymentController {

    private final PaymentVerificationService verification;
    private final RazorpayWebhookService webhooks;
    private final RateLimiter rateLimiter;
    private final HashingService hashing;
    private final int perMinute;

    public PublicPaymentController(PaymentVerificationService verification, RazorpayWebhookService webhooks,
            RateLimiter rateLimiter, HashingService hashing, AppProperties props) {
        this.verification = verification;
        this.webhooks = webhooks;
        this.rateLimiter = rateLimiter;
        this.hashing = hashing;
        this.perMinute = props.rateLimit().bookingPerMinute();
    }

    /** docs/10 §3.5. */
    @PostMapping("/api/v1/public/payments/razorpay/verify")
    public ApiResponse<VerificationView> verify(@Valid @RequestBody VerifyRequest body) {
        String ip = ClientIp.current();
        rateLimiter.acquireOrThrow("verify", ip == null ? "unknown" : hashing.hash(ip), perMinute, Duration.ofMinutes(1));
        return ApiResponse.ok(verification.verify(body));
    }

    /** docs/10 §5: raw body for the signature; 2xx only after the event row is committed. */
    @PostMapping(value = "/api/v1/webhooks/razorpay")
    public ResponseEntity<Void> webhook(@RequestBody byte[] body,
            @RequestHeader(value = "X-Razorpay-Signature", required = false) String signature,
            @RequestHeader(value = "X-Razorpay-Event-Id", required = false) String eventId) {
        return webhooks.handle(body, signature, eventId) == RazorpayWebhookService.Response.ACCEPTED
                ? ResponseEntity.ok().build()
                : ResponseEntity.badRequest().build();
    }
}
