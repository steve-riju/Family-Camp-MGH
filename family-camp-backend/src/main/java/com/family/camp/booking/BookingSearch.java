package com.family.camp.booking;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;
import com.family.camp.common.validation.IndianMobile;

/**
 * Admin booking filters shared by the list and the Excel export, so an export always matches the filtered screen
 * (docs/12 §7). B2: unpaid (PENDING_PAYMENT) bookings are hidden unless {@code includeUnpaid} or asked for by status.
 */
public record BookingSearch(
        String q,
        List<String> statuses,
        String paymentStatus,
        boolean includeUnpaid,
        String accommodation,
        LocalDate night,
        LocalDate createdFrom,
        LocalDate createdTo) {

    static final Set<String> BOOKING_STATUSES = Set.of("PENDING_PAYMENT", "CONFIRMED", "PAYMENT_REVIEW", "CANCELLED");
    static final Set<String> PAYMENT_STATUSES = Set.of("NOT_INITIATED", "PENDING", "PAID", "FAILED", "PARTIALLY_REFUNDED", "REFUNDED");
    static final Set<String> ACCOMMODATION = Set.of("ANY", "NONE", "BED", "MAT");
    private static final Pattern REFERENCE = Pattern.compile("^FC\\d{0,2}-?[0-9A-Z]{0,6}$");
    private static final Pattern DIGITS = Pattern.compile("^\\d{4,9}$");

    public BookingSearch {
        q = q == null || q.isBlank() ? null : q.strip();
        if (q != null && q.length() > 100) {
            throw invalid("q", "Search text is too long");
        }
        statuses = statuses == null ? List.of() : statuses.stream().filter(s -> s != null && !s.isBlank())
                .map(s -> s.strip().toUpperCase(Locale.ROOT)).distinct().toList();
        for (String s : statuses) {
            if (!BOOKING_STATUSES.contains(s)) {
                throw invalid("status", "Unknown booking status");
            }
        }
        paymentStatus = paymentStatus == null || paymentStatus.isBlank() ? null : paymentStatus.strip().toUpperCase(Locale.ROOT);
        if (paymentStatus != null && !PAYMENT_STATUSES.contains(paymentStatus)) {
            throw invalid("paymentStatus", "Unknown payment status");
        }
        accommodation = accommodation == null || accommodation.isBlank() ? null : accommodation.strip().toUpperCase(Locale.ROOT);
        if (accommodation != null && !ACCOMMODATION.contains(accommodation)) {
            throw invalid("accommodation", "Unknown accommodation filter");
        }
        if (createdFrom != null && createdTo != null && createdTo.isBefore(createdFrom)) {
            throw invalid("createdTo", "End date is before start date");
        }
    }

    private static BusinessException invalid(String field, String message) {
        return new BusinessException(ErrorCode.VALIDATION_ERROR, ErrorCode.VALIDATION_ERROR.defaultMessage(), Map.of(field, message));
    }

    /** WHERE clause over {@code booking b} plus its positional parameters. */
    Where where(ZoneId zone) {
        List<String> clauses = new ArrayList<>();
        List<Object> args = new ArrayList<>();

        List<String> effective = new ArrayList<>(statuses);
        if (effective.isEmpty()) {
            effective.addAll(List.of("CONFIRMED", "PAYMENT_REVIEW", "CANCELLED"));
            if (includeUnpaid) {
                effective.add("PENDING_PAYMENT");
            }
        }
        clauses.add("b.booking_status IN (" + String.join(",", effective.stream().map(s -> "?").toList()) + ")");
        args.addAll(effective);

        if (paymentStatus != null) {
            clauses.add("b.payment_status = ?");
            args.add(paymentStatus);
        }
        if (q != null) {
            String upper = q.toUpperCase(Locale.ROOT).replace(" ", "");
            var mobile = IndianMobile.normalize(q);
            if (REFERENCE.matcher(upper).matches()) {
                clauses.add("b.public_reference LIKE ?");
                args.add(like(upper) + "%");
            } else if (mobile.isPresent()) {
                clauses.add("(b.primary_mobile = ? OR b.additional_mobile = ?)");
                args.add(mobile.get());
                args.add(mobile.get());
            } else if (DIGITS.matcher(q.replace(" ", "")).matches()) {
                clauses.add("(b.primary_mobile LIKE ? OR b.additional_mobile LIKE ?)");
                String suffix = "%" + q.replace(" ", "");
                args.add(suffix);
                args.add(suffix);
            } else {
                clauses.add("EXISTS (SELECT 1 FROM participant sp WHERE sp.booking_id = b.id AND "
                        + "(sp.full_name LIKE ? OR sp.church_name LIKE ? OR sp.place LIKE ?))");
                String text = "%" + like(q) + "%";
                args.add(text);
                args.add(text);
                args.add(text);
            }
        }
        if (accommodation != null) {
            switch (accommodation) {
                case "NONE" -> clauses.add("NOT EXISTS (SELECT 1 FROM participant ap WHERE ap.booking_id = b.id "
                        + "AND ap.participant_status = 'ACTIVE' AND ap.accommodation_type IS NOT NULL)");
                case "ANY" -> clauses.add("EXISTS (SELECT 1 FROM participant ap WHERE ap.booking_id = b.id "
                        + "AND ap.participant_status = 'ACTIVE' AND ap.accommodation_type IS NOT NULL)");
                default -> {
                    clauses.add("EXISTS (SELECT 1 FROM participant ap WHERE ap.booking_id = b.id "
                            + "AND ap.participant_status = 'ACTIVE' AND ap.accommodation_type = ?)");
                    args.add(accommodation);
                }
            }
        }
        if (night != null) {
            clauses.add("EXISTS (SELECT 1 FROM participant_accommodation_night nn JOIN participant np ON np.id = nn.participant_id "
                    + "WHERE np.booking_id = b.id AND nn.night_date = ? AND nn.status <> 'CANCELLED')");
            args.add(night);
        }
        if (createdFrom != null) {
            clauses.add("b.created_at >= ?");
            args.add(utcStartOf(createdFrom, zone));
        }
        if (createdTo != null) {
            clauses.add("b.created_at < ?");
            args.add(utcStartOf(createdTo.plusDays(1), zone));
        }
        return new Where(" WHERE " + String.join(" AND ", clauses), args.toArray());
    }

    /** Applied filters for the export's info sheet and the audit record (never contains contact data). */
    Map<String, Object> describe() {
        Map<String, Object> m = new LinkedHashMap<>();
        if (q != null) {
            m.put("search", IndianMobile.normalize(q).map(IndianMobile::mask).orElse(q));
        }
        m.put("statuses", statuses.isEmpty() ? (includeUnpaid ? "all, including unpaid" : "registered (unpaid hidden)") : statuses);
        if (paymentStatus != null) {
            m.put("paymentStatus", paymentStatus);
        }
        if (accommodation != null) {
            m.put("accommodation", accommodation);
        }
        if (night != null) {
            m.put("night", night.toString());
        }
        if (createdFrom != null) {
            m.put("createdFrom", createdFrom.toString());
        }
        if (createdTo != null) {
            m.put("createdTo", createdTo.toString());
        }
        return m;
    }

    private static LocalDateTime utcStartOf(LocalDate day, ZoneId zone) {
        return day.atStartOfDay(zone).withZoneSameInstant(ZoneOffset.UTC).toLocalDateTime();
    }

    private static String like(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    record Where(String sql, Object[] args) {
    }
}
