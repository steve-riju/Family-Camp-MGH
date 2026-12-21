package com.family.camp.settings;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.family.camp.common.response.ApiResponse;
import com.family.camp.settings.AdminSettingsDtos.CampSettingsView;
import com.family.camp.settings.AdminSettingsDtos.ClosePermanentlyRequest;
import com.family.camp.settings.AdminSettingsDtos.RegistrationModeRequest;
import com.family.camp.settings.AdminSettingsDtos.UpdateEventSettingsRequest;
import com.family.camp.settings.AdminSettingsDtos.UpdateRegistrationWindowRequest;

import jakarta.validation.Valid;

/** docs/10 §4.6 camp settings, plus the D1 registration controls. */
@RestController
@RequestMapping("/api/v1/admin/settings/camp")
public class AdminSettingsController {

    private final CampSettingsService service;

    public AdminSettingsController(CampSettingsService service) {
        this.service = service;
    }

    @GetMapping
    public ApiResponse<CampSettingsView> get() {
        return ApiResponse.ok(service.get());
    }

    @PatchMapping
    public ApiResponse<CampSettingsView> updateEvent(@Valid @RequestBody UpdateEventSettingsRequest body) {
        return ApiResponse.ok(service.updateEventDetails(body));
    }

    @PutMapping("/registration-window")
    public ApiResponse<CampSettingsView> updateWindow(@Valid @RequestBody UpdateRegistrationWindowRequest body) {
        return ApiResponse.ok(service.updateRegistrationWindow(body));
    }

    @PostMapping("/registration/pause")
    public ApiResponse<CampSettingsView> pause(@Valid @RequestBody RegistrationModeRequest body) {
        return ApiResponse.ok(service.pause(body));
    }

    @PostMapping("/registration/reopen")
    public ApiResponse<CampSettingsView> reopen(@Valid @RequestBody RegistrationModeRequest body) {
        return ApiResponse.ok(service.reopen(body));
    }

    @PostMapping("/registration/close-permanently")
    public ApiResponse<CampSettingsView> closePermanently(@Valid @RequestBody ClosePermanentlyRequest body) {
        return ApiResponse.ok(service.closePermanently(body));
    }
}
