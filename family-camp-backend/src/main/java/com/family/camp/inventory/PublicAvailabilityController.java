package com.family.camp.inventory;

import java.time.LocalDate;
import java.util.List;

import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import com.family.camp.common.response.ApiResponse;

/**
 * docs/03 §3: bed/mat availability by night for the landing page. Indicative only (the hold at checkout is
 * authoritative) and yes/no per night/type/pool — counts are not published.
 */
@RestController
public class PublicAvailabilityController {

    public record PoolAvailability(LocalDate nightDate, AccommodationType type, AccommodationPool pool, boolean available) {
    }

    private final InventoryPoolRepository pools;

    public PublicAvailabilityController(InventoryPoolRepository pools) {
        this.pools = pools;
    }

    @GetMapping("/api/v1/public/availability")
    @Transactional(readOnly = true)
    public ApiResponse<List<PoolAvailability>> get() {
        return ApiResponse.ok(pools.findAllByOrderByNightDateAscAccommodationTypeAscPoolCodeAsc().stream()
                .map(p -> new PoolAvailability(p.getNightDate(), p.getAccommodationType(), p.getPoolCode(),
                        p.computedAvailable() > 0))
                .toList());
    }
}
