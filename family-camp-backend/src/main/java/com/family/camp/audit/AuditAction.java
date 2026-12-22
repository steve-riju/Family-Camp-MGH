package com.family.camp.audit;

/** Audit action names (audit_log.action). Kept as strings so new actions need no schema change. */
public final class AuditAction {

    public static final String ADMIN_BOOTSTRAPPED = "ADMIN_BOOTSTRAPPED";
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

    private AuditAction() {
    }
}
