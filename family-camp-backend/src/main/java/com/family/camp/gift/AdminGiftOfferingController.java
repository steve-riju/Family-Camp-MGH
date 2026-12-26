package com.family.camp.gift;

import java.time.LocalDate;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.family.camp.common.response.ApiResponse;
import com.family.camp.gift.GiftOfferingDtos.Detail;
import com.family.camp.gift.GiftOfferingDtos.Page;
import com.family.camp.gift.GiftOfferingDtos.RefundRequest;

import jakarta.validation.Valid;

/**
 * Standalone gift offerings in the admin portal (ROLE_ADMIN via /api/v1/admin/**). The report and its CSV/XLSX
 * export are the "gifts" report under /api/v1/admin/reports.
 */
@RestController
@RequestMapping("/api/v1/admin/gift-offerings")
public class AdminGiftOfferingController {

    private final AdminGiftOfferingService service;

    public AdminGiftOfferingController(AdminGiftOfferingService service) {
        this.service = service;
    }

    @GetMapping
    public ApiResponse<Page> list(@RequestParam(required = false) String q,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "date") String sort, @RequestParam(defaultValue = "desc") String direction,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return ApiResponse.ok(service.list(q, status, from, to, sort, direction, page, size));
    }

    @GetMapping("/{id}")
    public ApiResponse<Detail> detail(@PathVariable long id) {
        return ApiResponse.ok(service.detail(id));
    }

    @PostMapping("/{id}/refunds")
    public ApiResponse<Detail> recordRefund(@PathVariable long id, @Valid @RequestBody RefundRequest req) {
        return ApiResponse.ok(service.recordRefund(id, req));
    }
}
