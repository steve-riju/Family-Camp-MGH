package com.family.camp.common;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;
import com.family.camp.common.response.ApiResponse;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

/** Test-only endpoints used to exercise the API foundation. Not part of the application. */
@RestController
@RequestMapping("/api/v1/public/foundation-test")
class FoundationTestController {

    record EchoRequest(@NotBlank(message = "Name is required.") String name,
                       @NotNull(message = "Age is required.") @Min(value = 0, message = "Age must be zero or greater.") Integer age) {
    }

    @PostMapping("/echo")
    ApiResponse<EchoRequest> echo(@Valid @RequestBody EchoRequest request) {
        return ApiResponse.ok(request);
    }

    @GetMapping("/business-error")
    ApiResponse<Void> businessError() {
        throw new BusinessException(ErrorCode.REGISTRATION_CLOSED);
    }

    @GetMapping("/unexpected-error")
    ApiResponse<Void> unexpectedError() {
        throw new IllegalStateException("secret internal detail: jdbc:mysql://db-host/password=hunter2");
    }
}
