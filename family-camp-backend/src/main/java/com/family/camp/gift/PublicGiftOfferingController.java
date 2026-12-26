package com.family.camp.gift;

import java.time.Duration;

import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.family.camp.audit.ClientIp;
import com.family.camp.common.ratelimit.RateLimiter;
import com.family.camp.common.response.ApiResponse;
import com.family.camp.config.AppProperties;
import com.family.camp.gift.GiftOfferingDtos.AccessRequest;
import com.family.camp.gift.GiftOfferingDtos.CreateRequest;
import com.family.camp.gift.GiftOfferingDtos.OfferingView;
import com.family.camp.gift.GiftOfferingDtos.VerifyRequest;
import com.family.camp.security.HashingService;

import jakarta.validation.Valid;

/**
 * Standalone gift offerings (V14): anonymous, CSRF-exempt, rate limited per client IP. Separate from the booking
 * endpoints. The receipt link secret travels in request bodies (never in URLs) so it stays out of access logs.
 */
@RestController
@RequestMapping("/api/v1/public/gift-offerings")
public class PublicGiftOfferingController {

    private final GiftOfferingService service;
    private final RateLimiter rateLimiter;
    private final HashingService hashing;
    private final AppProperties.RateLimit limits;

    public PublicGiftOfferingController(GiftOfferingService service, RateLimiter rateLimiter, HashingService hashing,
            AppProperties props) {
        this.service = service;
        this.rateLimiter = rateLimiter;
        this.hashing = hashing;
        this.limits = props.rateLimit();
    }

    /** Validates and creates the offering and its Razorpay order. Idempotency-Key is required. */
    @PostMapping
    public ApiResponse<OfferingView> create(@Valid @RequestBody CreateRequest body,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        rateLimiter.acquireOrThrow("gift-create", clientKey(), limits.bookingPerMinute(), Duration.ofMinutes(1));
        return ApiResponse.ok(service.create(body, idempotencyKey));
    }

    /** Razorpay checkout callback; the payment is confirmed only from Razorpay's own data. Idempotent. */
    @PostMapping("/verify")
    public ApiResponse<OfferingView> verify(@Valid @RequestBody VerifyRequest body) {
        rateLimiter.acquireOrThrow("gift-verify", clientKey(), limits.bookingPerMinute(), Duration.ofMinutes(1));
        return ApiResponse.ok(service.verify(body));
    }

    /** Status and (after verified success) the receipt; refresh=true re-checks an unpaid offering with Razorpay. */
    @PostMapping("/status")
    public ApiResponse<OfferingView> status(@Valid @RequestBody AccessRequest body) {
        rateLimiter.acquireOrThrow("gift-status", clientKey(), limits.quotePerMinute(), Duration.ofMinutes(1));
        return ApiResponse.ok(service.status(body));
    }

    private String clientKey() {
        String ip = ClientIp.current();
        return ip == null ? "unknown" : hashing.hash(ip);
    }
}
