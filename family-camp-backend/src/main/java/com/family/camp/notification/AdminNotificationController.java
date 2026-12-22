package com.family.camp.notification;

import java.util.Map;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.family.camp.common.response.ApiResponse;
import com.family.camp.notification.AdminNotificationService.Counts;
import com.family.camp.notification.AdminNotificationService.NotificationPage;
import com.family.camp.notification.AdminNotificationService.ResolveNotificationRequest;

import jakarta.validation.Valid;

/** In-portal admin notifications with read/unread state. ROLE_ADMIN. */
@RestController
@RequestMapping("/api/v1/admin/notifications")
public class AdminNotificationController {

    private final AdminNotificationService service;

    public AdminNotificationController(AdminNotificationService service) {
        this.service = service;
    }

    @GetMapping
    public ApiResponse<NotificationPage> list(@RequestParam(required = false) String filter,
            @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "25") int size) {
        return ApiResponse.ok(service.list(filter, page, size));
    }

    @GetMapping("/counts")
    public ApiResponse<Counts> counts() {
        return ApiResponse.ok(service.counts());
    }

    @PostMapping("/{id}/read")
    public ApiResponse<Counts> read(@PathVariable long id) {
        service.markRead(id);
        return ApiResponse.ok(service.counts());
    }

    @PostMapping("/{id}/unread")
    public ApiResponse<Counts> unread(@PathVariable long id) {
        service.markUnread(id);
        return ApiResponse.ok(service.counts());
    }

    @PostMapping("/read-all")
    public ApiResponse<Map<String, Integer>> readAll() {
        return ApiResponse.ok(Map.of("marked", service.markAllRead()));
    }

    @PostMapping("/{id}/resolve")
    public ApiResponse<Counts> resolve(@PathVariable long id, @Valid @RequestBody ResolveNotificationRequest req) {
        service.resolve(id, req);
        return ApiResponse.ok(service.counts());
    }
}
