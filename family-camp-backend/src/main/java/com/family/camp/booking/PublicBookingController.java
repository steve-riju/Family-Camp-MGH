package com.family.camp.booking;

import java.time.Duration;

import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.family.camp.audit.ClientIp;
import com.family.camp.booking.PublicBookingDtos.BookingDetails;
import com.family.camp.booking.PublicBookingDtos.CheckoutView;
import com.family.camp.booking.PublicBookingDtos.PaymentAttemptRequest;
import com.family.camp.booking.PublicBookingDtos.QuoteView;
import com.family.camp.common.ratelimit.RateLimiter;
import com.family.camp.common.response.ApiResponse;
import com.family.camp.config.AppProperties;
import com.family.camp.security.HashingService;

import jakarta.validation.Valid;

/** Public booking endpoints (docs/10 §3). Anonymous, CSRF-exempt, rate limited per client IP. */
@RestController
@RequestMapping("/api/v1/public")
public class PublicBookingController {

    private final QuoteService quoteService;
    private final CheckoutService checkoutService;
    private final PublicLookupService lookupService;
    private final RateLimiter rateLimiter;
    private final HashingService hashing;
    private final AppProperties.RateLimit limits;

    public PublicBookingController(QuoteService quoteService, CheckoutService checkoutService,
            PublicLookupService lookupService, RateLimiter rateLimiter, HashingService hashing,
            AppProperties props) {
        this.quoteService = quoteService;
        this.checkoutService = checkoutService;
        this.lookupService = lookupService;
        this.rateLimiter = rateLimiter;
        this.hashing = hashing;
        this.limits = props.rateLimit();
    }

    @PostMapping("/booking-quotes")
    public ApiResponse<QuoteView> quote(@Valid @RequestBody BookingDetails body) {
        rateLimiter.acquireOrThrow("quote", clientKey(), limits.quotePerMinute(), Duration.ofMinutes(1));
        return ApiResponse.ok(quoteService.quote(body));
    }

    /** docs/10 §3.4: booking + five-minute hold + Razorpay order. Idempotency-Key is required. */
    @PostMapping("/bookings")
    public ApiResponse<CheckoutView> create(@Valid @RequestBody BookingDetails body,
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey) {
        rateLimiter.acquireOrThrow("booking", clientKey(), limits.bookingPerMinute(), Duration.ofMinutes(1));
        return ApiResponse.ok(checkoutService.create(body, idempotencyKey));
    }

    /** Pay again for an unpaid booking (A8; only while registration is open, B1). */
    @PostMapping("/bookings/{reference}/payment-attempts")
    public ApiResponse<CheckoutView> retry(@PathVariable String reference, @Valid @RequestBody PaymentAttemptRequest body) {
        rateLimiter.acquireOrThrow("booking", clientKey(), limits.bookingPerMinute(), Duration.ofMinutes(1));
        return ApiResponse.ok(checkoutService.retry(reference, body.mobile()));
    }

    /** FR-PUB-14 / A11: lookup by primary mobile (no OTP; disclosed privacy risk). Never cached. */
    @PostMapping("/bookings/lookup")
    public ResponseEntity<ApiResponse<PublicLookupService.LookupView>> lookup(@Valid @RequestBody PaymentAttemptRequest body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.ok(lookupService.lookup(body.mobile(), ClientIp.current())));
    }

    private String clientKey() {
        String ip = ClientIp.current();
        return ip == null ? "unknown" : hashing.hash(ip);
    }
}
