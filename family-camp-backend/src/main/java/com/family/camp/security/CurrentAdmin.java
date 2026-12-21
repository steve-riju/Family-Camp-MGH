package com.family.camp.security;

import java.util.Optional;

import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;

/** Access to the admin of the current request. */
public final class CurrentAdmin {

    private CurrentAdmin() {
    }

    public static Optional<AdminPrincipal> find() {
        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        if (auth != null && auth.getPrincipal() instanceof AdminPrincipal principal) {
            return Optional.of(principal);
        }
        return Optional.empty();
    }

    public static AdminPrincipal require() {
        return find().orElseThrow(() -> new BusinessException(ErrorCode.ADMIN_UNAUTHENTICATED));
    }
}
