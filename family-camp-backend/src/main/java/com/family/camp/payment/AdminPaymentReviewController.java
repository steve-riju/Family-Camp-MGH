package com.family.camp.payment;

import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.family.camp.common.response.ApiResponse;
import com.family.camp.payment.AdminPaymentReviewDtos.ManualCollectionRequest;
import com.family.camp.payment.AdminPaymentReviewDtos.ManualCollectionView;
import com.family.camp.payment.AdminPaymentReviewDtos.MarkRefundProcessedRequest;
import com.family.camp.payment.AdminPaymentReviewDtos.Refund;
import com.family.camp.payment.AdminPaymentReviewDtos.ResolveRequest;
import com.family.camp.payment.AdminPaymentReviewDtos.ReviewDetail;
import com.family.camp.payment.AdminPaymentReviewDtos.ReviewPage;

import jakarta.validation.Valid;

/** Payment review queue, recorded refunds and manual collections (D10, B3, B4, A12). ROLE_ADMIN. */
@RestController
@RequestMapping("/api/v1/admin")
@Validated
public class AdminPaymentReviewController {

    private final AdminPaymentReviewService reviews;
    private final ManualCollectionService collections;

    public AdminPaymentReviewController(AdminPaymentReviewService reviews, ManualCollectionService collections) {
        this.reviews = reviews;
        this.collections = collections;
    }

    @GetMapping("/payment-reviews")
    public ApiResponse<ReviewPage> list(@RequestParam(required = false) String status,
            @RequestParam(required = false) String reason, @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size) {
        return ApiResponse.ok(reviews.list(status, reason, page, size));
    }

    @GetMapping("/payment-reviews/{id}")
    public ApiResponse<ReviewDetail> detail(@PathVariable long id) {
        return ApiResponse.ok(reviews.detail(id));
    }

    @PostMapping("/payment-reviews/{id}/resolve")
    public ApiResponse<ReviewDetail> resolve(@PathVariable long id, @Valid @RequestBody ResolveRequest req) {
        return ApiResponse.ok(reviews.resolve(id, req));
    }

    @PostMapping("/refunds/{id}/mark-processed")
    public ApiResponse<Refund> markProcessed(@PathVariable long id, @Valid @RequestBody MarkRefundProcessedRequest req) {
        return ApiResponse.ok(reviews.markRefundProcessed(id, req));
    }

    @PostMapping("/bookings/{reference}/refunds")
    public ApiResponse<Refund> recordRefund(@PathVariable String reference,
            @Valid @RequestBody AdminPaymentReviewDtos.ModificationRefundRequest req) {
        return ApiResponse.ok(reviews.recordModificationRefund(reference, req));
    }

    @PostMapping("/bookings/{reference}/manual-collections")
    public ApiResponse<ManualCollectionView> recordCollection(@PathVariable String reference,
            @Valid @RequestBody ManualCollectionRequest req) {
        return ApiResponse.ok(collections.record(reference, req));
    }
}
