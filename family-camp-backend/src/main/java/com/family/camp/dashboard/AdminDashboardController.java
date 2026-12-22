package com.family.camp.dashboard;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.family.camp.common.response.ApiResponse;
import com.family.camp.dashboard.DashboardDtos.DashboardSummary;

/** docs/10 §4.2: booking, participant, payment and accommodation KPIs. ROLE_ADMIN via /api/v1/admin/**. */
@RestController
@RequestMapping("/api/v1/admin/dashboard")
public class AdminDashboardController {

    private final DashboardService service;

    public AdminDashboardController(DashboardService service) {
        this.service = service;
    }

    @GetMapping("/summary")
    public ApiResponse<DashboardSummary> summary() {
        return ApiResponse.ok(service.summary());
    }
}
