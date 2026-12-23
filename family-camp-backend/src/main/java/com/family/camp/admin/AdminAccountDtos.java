package com.family.camp.admin;

import java.time.OffsetDateTime;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Admin account management and password change. Passwords are request-only and masked in toString. */
public final class AdminAccountDtos {

    private AdminAccountDtos() {
    }

    public static final int MIN_PASSWORD = AdminBootstrap.MIN_PASSWORD_LENGTH;
    public static final int MAX_PASSWORD = 128;

    public record AdminAccount(Long id, String username, String displayName, String email, String status,
            boolean usingInitialPassword, boolean you, OffsetDateTime lastLoginAt, OffsetDateTime createdAt, int version) {
    }

    public record CreateAdminRequest(
            @NotBlank @Size(max = 100) String displayName,
            @NotBlank @Pattern(regexp = "^[A-Za-z0-9._-]{3,64}$",
                    message = "Use 3-64 letters, digits, dots, underscores or hyphens") String username,
            @Email @Size(max = 254) String email) {
    }

    public record DisableAdminRequest(@NotNull Integer version, @Size(max = 500) String reason) {
    }

    public record ChangePasswordRequest(
            @NotBlank @Size(max = MAX_PASSWORD) String currentPassword,
            @NotBlank @Size(min = MIN_PASSWORD, max = MAX_PASSWORD,
                    message = "Use " + MIN_PASSWORD + " to " + MAX_PASSWORD + " characters") String newPassword,
            @NotBlank @Size(max = MAX_PASSWORD) String confirmPassword) {
        @Override
        public String toString() {
            return "ChangePasswordRequest[****]";
        }
    }
}
