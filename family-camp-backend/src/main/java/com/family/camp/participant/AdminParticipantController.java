package com.family.camp.participant;

import java.time.LocalDate;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.family.camp.common.response.ApiResponse;
import com.family.camp.participant.ParticipantSearchDtos.ParticipantPage;

/** docs/10 §4.3 participant search (ROLE_ADMIN). Corrections use the audited booking edit. */
@RestController
@RequestMapping("/api/v1/admin/participants")
public class AdminParticipantController {

    private final ParticipantSearchService service;

    public AdminParticipantController(ParticipantSearchService service) {
        this.service = service;
    }

    @GetMapping
    public ApiResponse<ParticipantPage> search(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) String scope,
            @RequestParam(required = false) String ageClass,
            @RequestParam(required = false) String gender,
            @RequestParam(required = false) LocalDate day,
            @RequestParam(required = false) String accommodation,
            @RequestParam(required = false) String room,
            @RequestParam(defaultValue = "false") boolean duplicates,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "25") int size,
            @RequestParam(required = false) String sort) {
        return ApiResponse.ok(service.search(
                new ParticipantSearchService.Filters(q, scope, ageClass, gender, day, accommodation, room, duplicates),
                page, size, sort));
    }
}
