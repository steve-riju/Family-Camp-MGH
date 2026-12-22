package com.family.camp.pricing;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.family.camp.common.response.ApiResponse;

/**
 * docs/10 §3.2 informational price summary (paise). Only the published (locked) version is shown;
 * before publication {@code published=false} and no amounts are returned.
 */
@RestController
@RequestMapping("/api/v1/public/pricing")
public class PublicPricingController {

    public record Rate(long grossPerNight, long subsidyPerNight, long participantPerNight) {
    }

    public record PublicPricingView(boolean published, String currency, Integer childMaxAge, Long adultRegistrationFee,
            Long childRegistrationFee, Rate bed, Rate mat) {
    }

    private final PricingVersionRepository repository;

    public PublicPricingController(PricingVersionRepository repository) {
        this.repository = repository;
    }

    @GetMapping
    public ApiResponse<PublicPricingView> get() {
        return ApiResponse.ok(repository.findCurrent().filter(PricingVersion::isLocked)
                .map(p -> new PublicPricingView(true, "INR", (int) p.getChildMaxAge(), p.getAdultRegistrationFeePaise(),
                        p.getChildRegistrationFeePaise(),
                        new Rate(p.getBedGrossPerNightPaise(), p.getBedSubsidyPerNightPaise(), p.bedNetPerNightPaise()),
                        new Rate(p.getMatGrossPerNightPaise(), p.getMatSubsidyPerNightPaise(), p.matNetPerNightPaise())))
                .orElse(new PublicPricingView(false, "INR", null, null, null, null, null)));
    }
}
