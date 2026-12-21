package com.family.camp.pricing;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.family.camp.common.response.ApiResponse;
import com.family.camp.pricing.AdminPricingDtos.PricingView;
import com.family.camp.pricing.AdminPricingDtos.PublishLockRequest;
import com.family.camp.pricing.AdminPricingDtos.UpdateDraftPricingRequest;

import jakarta.validation.Valid;

/** docs/10 §4.6 pricing endpoints. */
@RestController
@RequestMapping("/api/v1/admin/pricing")
public class AdminPricingController {

    private final PricingService service;

    public AdminPricingController(PricingService service) {
        this.service = service;
    }

    @GetMapping
    public ApiResponse<PricingView> get() {
        return ApiResponse.ok(service.current());
    }

    @PutMapping("/draft")
    public ApiResponse<PricingView> updateDraft(@Valid @RequestBody UpdateDraftPricingRequest body) {
        return ApiResponse.ok(service.updateDraft(body));
    }

    @PostMapping("/publish-lock")
    public ApiResponse<PricingView> publishLock(@Valid @RequestBody PublishLockRequest body) {
        return ApiResponse.ok(service.publishLock(body));
    }
}
