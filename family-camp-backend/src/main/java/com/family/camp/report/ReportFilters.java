package com.family.camp.report;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;

/**
 * Report filters (docs/12 §4). status: REGISTERED (default: confirmed + payment review, A8), CONFIRMED,
 * PAYMENT_REVIEW or CANCELLED; unpaid bookings are never reported. from/to: IST calendar dates, inclusive.
 * day: a camp day; night: a camp night. accommodation: BED, MAT_MALE, MAT_FEMALE or NONE.
 */
public record ReportFilters(LocalDate from, LocalDate to, String status, LocalDate day, LocalDate night,
        String ageClass, String accommodation, String q) {

    static final Set<String> STATUSES = Set.of("REGISTERED", "CONFIRMED", "PAYMENT_REVIEW", "CANCELLED");
    static final Set<String> AGE_CLASSES = Set.of("ADULT", "CHILD");
    static final Set<String> ACCOMMODATION = Set.of("BED", "MAT_MALE", "MAT_FEMALE", "NONE");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);

    public ReportFilters {
        status = blank(status) ? "REGISTERED" : status.strip().toUpperCase(Locale.ROOT);
        ageClass = blank(ageClass) ? null : ageClass.strip().toUpperCase(Locale.ROOT);
        accommodation = blank(accommodation) ? null : accommodation.strip().toUpperCase(Locale.ROOT);
        q = blank(q) ? null : q.strip();
    }

    /** Rejects unknown values and dates outside the camp; only filters the report accepts are kept. */
    ReportFilters validFor(ReportType type, List<LocalDate> days, List<LocalDate> nights) {
        Map<String, String> errors = new LinkedHashMap<>();
        if (!STATUSES.contains(status)) {
            errors.put("status", "Unknown status");
        }
        if (ageClass != null && !AGE_CLASSES.contains(ageClass)) {
            errors.put("ageClass", "Unknown age group");
        }
        if (accommodation != null && !ACCOMMODATION.contains(accommodation)) {
            errors.put("accommodation", "Unknown accommodation");
        }
        if (from != null && to != null && from.isAfter(to)) {
            errors.put("to", "Must be on or after the start date");
        }
        if (day != null && !days.contains(day)) {
            errors.put("day", "Not a camp day");
        }
        if (night != null && !nights.contains(night)) {
            errors.put("night", "Not a camp night");
        }
        if (q != null && q.length() > 100) {
            errors.put("q", "At most 100 characters");
        }
        if (!errors.isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, ErrorCode.VALIDATION_ERROR.defaultMessage(), errors);
        }
        List<String> f = type.filters();
        return new ReportFilters(f.contains("from") ? from : null, f.contains("to") ? to : null,
                f.contains("status") ? status : null, f.contains("day") ? day : null, f.contains("night") ? night : null,
                f.contains("ageClass") ? ageClass : null, f.contains("accommodation") ? accommodation : null,
                f.contains("q") ? q : null);
    }

    /** Human-readable applied filters, shown on screen and in exports (docs/12 §5). */
    Map<String, String> describe(ReportType type) {
        Map<String, String> m = new LinkedHashMap<>();
        if (type.filters().contains("status")) {
            m.put("Bookings", switch (status) {
                case "CONFIRMED" -> "Confirmed";
                case "PAYMENT_REVIEW" -> "Payment under review";
                case "CANCELLED" -> "Cancelled";
                default -> "Registered (confirmed and payment under review)";
            });
        }
        if (from != null) {
            m.put("From", from.format(DAY));
        }
        if (to != null) {
            m.put("To", to.format(DAY));
        }
        if (day != null) {
            m.put("Camp day", day.format(DAY));
        }
        if (night != null) {
            m.put("Night", "Night of " + night.format(DAY));
        }
        if (ageClass != null) {
            m.put("Age group", ageClass.equals("CHILD") ? "Children (12 and under)" : "Adults (13 and over)");
        }
        if (accommodation != null) {
            m.put("Accommodation", switch (accommodation) {
                case "BED" -> "Bed, family room";
                case "MAT_MALE" -> "Mat, men's dormitory";
                case "MAT_FEMALE" -> "Mat, women's dormitory";
                default -> "No accommodation";
            });
        }
        if (q != null) {
            m.put("Search", q);
        }
        return m;
    }

    /** SQL list for the booking status filter; values come from a fixed set, never from the request. */
    String statusSql() {
        return switch (status) {
            case "CONFIRMED" -> "('CONFIRMED')";
            case "PAYMENT_REVIEW" -> "('PAYMENT_REVIEW')";
            case "CANCELLED" -> "('CANCELLED')";
            default -> "('CONFIRMED','PAYMENT_REVIEW')";
        };
    }

    private static boolean blank(String s) {
        return s == null || s.isBlank();
    }
}
