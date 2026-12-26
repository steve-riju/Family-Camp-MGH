package com.family.camp.report;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/** The reports of docs/12 §3 with the filters each one accepts. */
public enum ReportType {

    SUMMARY("summary", "Registration summary", "People",
            "Bookings and participants by booking status, payment status and registration date.",
            List.of("from", "to", "status")),
    REGISTRATIONS("registrations", "Participant register", "People",
            "Every participant with age, church, attendance days and accommodation.",
            List.of("from", "to", "status", "day", "ageClass", "accommodation", "q")),
    ATTENDANCE("attendance", "Attendance register", "People",
            "A separate list for each camp day, for check-in.",
            List.of("status", "day", "ageClass", "q")),
    CHURCHES("churches", "Church and place summary", "People",
            "Bookings and participants grouped by church and place.",
            List.of("status", "q")),
    AGES("ages", "Age-wise summary", "People",
            "Children (12 and under) and adults, overall and by camp day.",
            List.of("status")),
    DUPLICATES("duplicates", "Possible duplicate participants", "People",
            "Same name and age within a year in different paid bookings (D6). Warning only: nothing is merged.",
            List.of()),
    ACCOMMODATION("accommodation", "Accommodation demand", "Accommodation",
            "Places by night and type: stock, paid, held, allocated, cancelled and available.",
            List.of("night")),
    ROOMS("rooms", "Room occupancy", "Accommodation",
            "Each room and night: capacity, stock, places used and places left.",
            List.of("night", "q")),
    STAY("stay", "Stay duration", "Accommodation",
            "Participants staying one night or both nights, by accommodation type and age group.",
            List.of("status")),
    ALLOCATIONS("allocations", "Room allocation list", "Accommodation",
            "Who is in which room each night, and who is still waiting for a room.",
            List.of("night", "accommodation", "q")),
    PAYMENTS("payments", "Payment reconciliation", "Money",
            "Every Razorpay payment with its verification, webhook and reconciliation state.",
            List.of("from", "to", "q")),
    SUBSIDIES("subsidies", "Subsidy and financial summary", "Money",
            "Fees, accommodation, MGH subsidy, collections, refunds and balances.",
            List.of("status")),
    REFUNDS("refunds", "Cancellations and refunds", "Money",
            "Cancelled bookings and participants, and every recorded refund.",
            List.of("from", "to", "q")),
    GIFTS("gifts", "Gift offerings", "Money",
            "Standalone gift offerings (no booking) and gifts added to bookings, shown separately: collected, "
                    + "pending, failed, refunded and net.",
            List.of("from", "to", "q")),
    AUDIT("audit", "Audit report", "Admin",
            "Admin actions by person, date, action and target.",
            List.of("from", "to", "q"));

    private final String code;
    private final String title;
    private final String group;
    private final String description;
    private final List<String> filters;

    ReportType(String code, String title, String group, String description, List<String> filters) {
        this.code = code;
        this.title = title;
        this.group = group;
        this.description = description;
        this.filters = filters;
    }

    public String code() {
        return code;
    }

    public String title() {
        return title;
    }

    public String group() {
        return group;
    }

    public String description() {
        return description;
    }

    public List<String> filters() {
        return filters;
    }

    public static Optional<ReportType> of(String code) {
        String c = code == null ? "" : code.strip().toLowerCase(Locale.ROOT);
        for (ReportType t : values()) {
            if (t.code.equals(c)) {
                return Optional.of(t);
            }
        }
        return Optional.empty();
    }
}
