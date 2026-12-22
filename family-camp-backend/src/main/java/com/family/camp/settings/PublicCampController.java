package com.family.camp.settings;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.family.camp.common.response.ApiResponse;

/** docs/10 §3.1 public camp configuration. No admin-only details. */
@RestController
@RequestMapping("/api/v1/public/camp")
public class PublicCampController {

    /** Simplified public state: OPEN, NOT_YET_OPEN, PAUSED or CLOSED. */
    public enum PublicRegistrationStatus { OPEN, NOT_YET_OPEN, PAUSED, CLOSED }

    public record PublicCampView(
            String eventName,
            List<LocalDate> eventDates,
            List<LocalDate> accommodationNights,
            OffsetDateTime registrationOpensAt,
            /** Closing minute (A7): accepted until the end of this minute, IST. */
            OffsetDateTime registrationClosesAt,
            PublicRegistrationStatus registrationStatus,
            boolean registrationOpen,
            String publicHelpPhone,
            String publicHelpEmail,
            String termsVersion,
            int childMaxAge,
            long holdMinutes,
            List<String> languages,
            String currency) {
    }

    private final CampSettingsService service;

    public PublicCampController(CampSettingsService service) {
        this.service = service;
    }

    @GetMapping
    public ApiResponse<PublicCampView> get() {
        return ApiResponse.ok(service.publicView());
    }
}
