package com.family.camp.common.response;

import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.family.camp.common.web.RequestIdFilter;

/**
 * Standard response envelope (docs/10-API-SPECIFICATION.md section 1.2).
 * <p>
 * Success: {@code {"success":true,"data":{...},"meta":{"requestId":"..."}}}<br>
 * Error: {@code {"success":false,"error":{"code":"...","message":"...","fieldErrors":{...}},"meta":{...}}}
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiResponse<T>(boolean success, T data, ApiError error, Meta meta) {

    public static <T> ApiResponse<T> ok(T data) {
        return new ApiResponse<>(true, data, null, Meta.current());
    }

    public static ApiResponse<Void> failure(String code, String message, Map<String, String> fieldErrors) {
        return new ApiResponse<>(false, null, new ApiError(code, message, fieldErrors), Meta.current());
    }

    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public record ApiError(String code, String message, Map<String, String> fieldErrors) {
    }

    public record Meta(String requestId) {
        static Meta current() {
            return new Meta(RequestIdFilter.currentRequestId());
        }
    }
}
