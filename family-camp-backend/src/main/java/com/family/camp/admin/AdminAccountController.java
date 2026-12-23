package com.family.camp.admin;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.family.camp.admin.AdminAccountDtos.AdminAccount;
import com.family.camp.admin.AdminAccountDtos.CreateAdminRequest;
import com.family.camp.admin.AdminAccountDtos.DisableAdminRequest;
import com.family.camp.common.response.ApiResponse;

import jakarta.validation.Valid;

/** Admin Management page: list, add (shared initial password), remove (disable). */
@RestController
@RequestMapping("/api/v1/admin/admins")
public class AdminAccountController {

    private final AdminAccountService service;

    public AdminAccountController(AdminAccountService service) {
        this.service = service;
    }

    @GetMapping
    public ApiResponse<List<AdminAccount>> list() {
        return ApiResponse.ok(service.list());
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<AdminAccount> create(@Valid @RequestBody CreateAdminRequest request) {
        return ApiResponse.ok(service.create(request));
    }

    @PostMapping("/{id}/disable")
    public ApiResponse<AdminAccount> disable(@PathVariable Long id, @Valid @RequestBody DisableAdminRequest request) {
        return ApiResponse.ok(service.disable(id, request.version(), request.reason()));
    }
}
