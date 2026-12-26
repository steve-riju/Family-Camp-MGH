package com.family.camp.audit;

/** Audit action names (audit_log.action). Kept as strings so new actions need no schema change. */
public final class AuditAction {

    public static final String ADMIN_BOOTSTRAPPED = "ADMIN_BOOTSTRAPPED";
    public static final String ADMIN_CREATED = "ADMIN_CREATED";
    public static final String ADMIN_DISABLED = "ADMIN_DISABLED";
    public static final String ADMIN_PASSWORD_CHANGED = "ADMIN_PASSWORD_CHANGED";
    public static final String EVENT_SETTINGS_CHANGED = "EVENT_SETTINGS_CHANGED";
    public static final String REGISTRATION_WINDOW_CHANGED = "REGISTRATION_WINDOW_CHANGED";
    public static final String REGISTRATION_MODE_CHANGED = "REGISTRATION_MODE_CHANGED";
    public static final String PRICING_CHANGED = "PRICING_CHANGED";
    public static final String PRICING_LOCKED = "PRICING_LOCKED";
    public static final String BUILDING_CREATED = "BUILDING_CREATED";
    public static final String BUILDING_UPDATED = "BUILDING_UPDATED";
    public static final String FLOOR_CREATED = "FLOOR_CREATED";
    public static final String FLOOR_UPDATED = "FLOOR_UPDATED";
    public static final String ROOM_CREATED = "ROOM_CREATED";
    public static final String ROOM_UPDATED = "ROOM_UPDATED";
    public static final String CONTACT_REVEALED = "CONTACT_REVEALED";
    public static final String REPORT_EXPORTED = "REPORT_EXPORTED";
    public static final String DATABASE_BACKUP_CREATED = "DATABASE_BACKUP_CREATED";
    public static final String DATABASE_BACKUP_DOWNLOADED = "DATABASE_BACKUP_DOWNLOADED";
    public static final String PAYMENT_REVIEW_RESOLVED = "PAYMENT_REVIEW_RESOLVED";
    public static final String REFUND_RECORDED = "REFUND_RECORDED";
    public static final String REFUND_PROCESSED = "REFUND_PROCESSED";
    public static final String MANUAL_COLLECTION_RECORDED = "MANUAL_COLLECTION_RECORDED";
    public static final String NOTIFICATION_RESOLVED = "NOTIFICATION_RESOLVED";
    public static final String ROOM_ALLOCATED = "ROOM_ALLOCATED";
    public static final String ROOM_REALLOCATED = "ROOM_REALLOCATED";
    public static final String ROOM_ALLOCATION_RELEASED = "ROOM_ALLOCATION_RELEASED";
    public static final String EMAIL_RETRIED = "EMAIL_RETRIED";
    public static final String BOOKING_EDITED = "BOOKING_EDITED";
    public static final String BOOKING_CANCELLED = "BOOKING_CANCELLED";
    public static final String PARTICIPANTS_CANCELLED = "PARTICIPANTS_CANCELLED";
    public static final String DIFFERENCE_WAIVED = "DIFFERENCE_WAIVED";
    public static final String DUPLICATE_DISMISSED = "DUPLICATE_DISMISSED";
    public static final String GIFT_OFFERING_REFUND_RECORDED = "GIFT_OFFERING_REFUND_RECORDED";

    private AuditAction() {
    }
}
