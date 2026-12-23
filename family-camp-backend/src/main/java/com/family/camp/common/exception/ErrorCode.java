package com.family.camp.common.exception;

import org.springframework.http.HttpStatus;

/**
 * Stable machine-readable error codes (docs/10-API-SPECIFICATION.md section 7).
 * The frontend translates by code; {@link #defaultMessage} is an English fallback.
 */
public enum ErrorCode {

    VALIDATION_ERROR(HttpStatus.BAD_REQUEST, "Please correct the highlighted fields."),
    MOBILE_MISMATCH(HttpStatus.BAD_REQUEST, "The re-entered mobile number does not match."),
    ADMIN_UNAUTHENTICATED(HttpStatus.UNAUTHORIZED, "Authentication is required."),
    ADMIN_LOGIN_FAILED(HttpStatus.UNAUTHORIZED, "Invalid username or password, or the account is temporarily locked."),
    ADMIN_SESSION_IDLE(HttpStatus.UNAUTHORIZED, "Your session is about to expire due to inactivity."),
    ADMIN_SESSION_EXPIRED(HttpStatus.UNAUTHORIZED, "Your session has expired. Please log in again."),
    ADMIN_SESSION_REVOKED(HttpStatus.UNAUTHORIZED, "Your session has ended because the account was changed. Please log in again."),
    ADMIN_INITIAL_PASSWORD_NOT_CONFIGURED(HttpStatus.CONFLICT, "The initial admin password is not configured on the server."),
    FORBIDDEN(HttpStatus.FORBIDDEN, "You do not have permission to perform this action."),
    NOT_FOUND(HttpStatus.NOT_FOUND, "The requested resource was not found."),
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "This HTTP method is not supported for this resource."),
    UNSUPPORTED_MEDIA_TYPE(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "Unsupported content type."),
    CONCURRENT_MODIFICATION(HttpStatus.CONFLICT, "The record was changed by someone else. Please reload and try again."),
    REGISTRATION_CLOSED(HttpStatus.CONFLICT, "Registration is not open."),
    INVENTORY_UNAVAILABLE(HttpStatus.CONFLICT, "The requested accommodation is not available."),
    HOLD_EXPIRED(HttpStatus.CONFLICT, "The accommodation hold has expired."),
    PRICING_LOCKED(HttpStatus.CONFLICT, "Pricing is locked and cannot be changed."),
    REGISTRATION_PERMANENTLY_CLOSED(HttpStatus.CONFLICT, "Registration is closed permanently. Reopen it before making this change."),
    INVALID_STATE_TRANSITION(HttpStatus.CONFLICT, "This action is not allowed in the current state."),
    ROOM_HAS_ALLOCATIONS(HttpStatus.CONFLICT, "This change is not allowed while the room has active allocations."),
    INVENTORY_BELOW_COMMITMENTS(HttpStatus.CONFLICT, "This change would reduce inventory below held, paid or allocated places."),
    DATA_CONFLICT(HttpStatus.CONFLICT, "The change conflicts with existing data."),
    ROOM_ALLOCATION_CONFLICT(HttpStatus.CONFLICT, "This room allocation is not possible."),
    PAYMENT_ALREADY_PROCESSED(HttpStatus.CONFLICT, "This payment has already been processed."),
    PAYMENT_AMOUNT_MISMATCH(HttpStatus.UNPROCESSABLE_CONTENT, "Payment amount, currency or order does not match."),
    BACKUP_IN_PROGRESS(HttpStatus.CONFLICT, "A database backup is already being created. Please wait for it to finish."),
    BACKUP_NOT_AVAILABLE(HttpStatus.GONE, "This backup is no longer available. Please create a new one."),
    RATE_LIMITED(HttpStatus.TOO_MANY_REQUESTS, "Too many requests. Please try again later."),
    PAYMENT_PROVIDER_UNAVAILABLE(HttpStatus.BAD_GATEWAY, "The payment provider is currently unavailable."),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "An unexpected error occurred.");

    private final HttpStatus status;
    private final String defaultMessage;

    ErrorCode(HttpStatus status, String defaultMessage) {
        this.status = status;
        this.defaultMessage = defaultMessage;
    }

    public HttpStatus status() {
        return status;
    }

    public String defaultMessage() {
        return defaultMessage;
    }
}
