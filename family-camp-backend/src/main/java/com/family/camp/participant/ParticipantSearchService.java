package com.family.camp.participant;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.family.camp.booking.DuplicateService;
import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;
import com.family.camp.participant.ParticipantSearchDtos.Night;
import com.family.camp.participant.ParticipantSearchDtos.ParticipantPage;
import com.family.camp.participant.ParticipantSearchDtos.ParticipantRow;

/**
 * docs/06 §5 participant search: by name, church/place or booking reference, age class, gender, attendance day,
 * accommodation and room state, and possible duplicates (D6). Registered participants by default; cancelled ones and
 * unpaid checkouts only when asked (A8, B2). Read-only: corrections go through the audited booking edit (D9).
 */
@Service
public class ParticipantSearchService {

    static final int MAX_PAGE_SIZE = 100;
    private static final Set<String> SCOPES = Set.of("REGISTERED", "CANCELLED", "UNPAID");
    private static final Set<String> AGE_CLASSES = Set.of("CHILD", "ADULT");
    private static final Set<String> GENDERS = Set.of("MALE", "FEMALE");
    private static final Map<String, String> POOLS = Map.of("BED", "FAMILY", "MAT_MALE", "MALE", "MAT_FEMALE", "FEMALE");
    private static final Set<String> ROOM_STATES = Set.of("AWAITING", "ALLOCATED", "REVIEW");
    private static final Map<String, String> SORTS = Map.of(
            "name", "p.full_name", "age", "p.entered_age", "church", "p.church_name", "place", "p.place",
            "registered", "b.created_at");

    private final JdbcTemplate jdbc;
    private final DuplicateService duplicates;

    public ParticipantSearchService(JdbcTemplate jdbc, DuplicateService duplicates) {
        this.jdbc = jdbc;
        this.duplicates = duplicates;
    }

    public record Filters(String q, String scope, String ageClass, String gender, LocalDate day, String accommodation,
            String room, boolean duplicatesOnly) {
    }

    @Transactional(readOnly = true)
    public ParticipantPage search(Filters f, int page, int size, String sort) {
        if (page < 0) {
            throw invalid("page", "Page must be 0 or more");
        }
        int pageSize = Math.clamp(size, 1, MAX_PAGE_SIZE);
        Set<Long> suspected = duplicates.suspectedIds();
        List<String> where = new ArrayList<>();
        List<Object> args = new ArrayList<>();
        filter(f, suspected, where, args);
        String sql = " FROM participant p JOIN booking b ON b.id = p.booking_id WHERE " + String.join(" AND ", where);

        Long total = jdbc.queryForObject("SELECT COUNT(*)" + sql, Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(pageSize);
        pageArgs.add((long) page * pageSize);
        List<ParticipantRow> base = jdbc.query("""
                SELECT p.id, p.full_name, p.entered_age, p.age_category, p.gender, p.church_name, p.place,
                       p.participant_status, p.accommodation_type, b.public_reference, b.booking_status""" + sql
                + orderBy(sort) + " LIMIT ? OFFSET ?",
                (rs, i) -> new ParticipantRow(rs.getLong(1), rs.getString(2), rs.getInt(3), rs.getString(4), rs.getString(5),
                        rs.getString(6), rs.getString(7), rs.getString(8), rs.getString(10), rs.getString(11), List.of(),
                        rs.getString(9), null, List.of(), suspected.contains(rs.getLong(1))),
                pageArgs.toArray());
        return new ParticipantPage(withDetails(base), total == null ? 0 : total, page, pageSize);
    }

    private static void filter(Filters f, Set<Long> suspected, List<String> where, List<Object> args) {
        String scope = f.scope() == null || f.scope().isBlank() ? "REGISTERED" : f.scope().toUpperCase(Locale.ROOT);
        if (!SCOPES.contains(scope)) {
            throw invalid("scope", "Unknown scope");
        }
        switch (scope) {
            case "REGISTERED" -> where.add("b.booking_status IN ('CONFIRMED','PAYMENT_REVIEW') AND p.participant_status = 'ACTIVE'");
            case "CANCELLED" -> where.add("b.booking_status IN ('CONFIRMED','PAYMENT_REVIEW','CANCELLED') "
                    + "AND (p.participant_status = 'CANCELLED' OR b.booking_status = 'CANCELLED')");
            default -> where.add("b.booking_status = 'PENDING_PAYMENT'");
        }
        if (f.q() != null && !f.q().isBlank()) {
            String l = "%" + like(f.q().strip()) + "%";
            where.add("(p.full_name LIKE ? OR p.church_name LIKE ? OR p.place LIKE ? OR b.public_reference LIKE ?)");
            Collections.addAll(args, l, l, l, l);
        }
        if (f.ageClass() != null && !f.ageClass().isBlank()) {
            where.add("p.age_category = ?");
            args.add(oneOf("ageClass", f.ageClass(), AGE_CLASSES));
        }
        if (f.gender() != null && !f.gender().isBlank()) {
            where.add("p.gender = ?");
            args.add(oneOf("gender", f.gender(), GENDERS));
        }
        if (f.day() != null) {
            where.add("EXISTS (SELECT 1 FROM participant_attendance a WHERE a.participant_id = p.id AND a.camp_date = ?)");
            args.add(f.day());
        }
        String live = "SELECT 1 FROM participant_accommodation_night n WHERE n.participant_id = p.id AND n.status <> 'CANCELLED'";
        if (f.accommodation() != null && !f.accommodation().isBlank()) {
            String acc = f.accommodation().toUpperCase(Locale.ROOT);
            if (acc.equals("NONE")) {
                where.add("NOT EXISTS (" + live + ")");
            } else if (acc.equals("ANY")) {
                where.add("EXISTS (" + live + ")");
            } else if (POOLS.containsKey(acc)) {
                where.add("EXISTS (" + live + " AND n.pool_code = ?)");
                args.add(POOLS.get(acc));
            } else {
                throw invalid("accommodation", "Unknown accommodation");
            }
        }
        if (f.room() != null && !f.room().isBlank()) {
            String unallocated = "SELECT 1 FROM participant_accommodation_night n WHERE n.participant_id = p.id "
                    + "AND n.status = 'CONFIRMED' AND NOT EXISTS (SELECT 1 FROM room_allocation r "
                    + "WHERE r.active_accommodation_night_id = n.id)";
            String review = "SELECT 1 FROM participant_accommodation_night n WHERE n.participant_id = p.id "
                    + "AND n.status = 'PAYMENT_REVIEW'";
            switch (oneOf("room", f.room(), ROOM_STATES)) {
                case "AWAITING" -> where.add("EXISTS (" + unallocated + ")");
                case "REVIEW" -> where.add("EXISTS (" + review + ")");
                default -> where.add("EXISTS (" + live + ") AND NOT EXISTS (" + unallocated + ") AND NOT EXISTS (" + review + ")");
            }
        }
        if (f.duplicatesOnly()) {
            if (suspected.isEmpty()) {
                where.add("1 = 0");
            } else {
                where.add("p.id IN (" + String.join(",", Collections.nCopies(suspected.size(), "?")) + ")");
                args.addAll(suspected);
            }
        }
    }

    /** Attendance days and nights (with rooms) for the page's participants, in two queries. */
    private List<ParticipantRow> withDetails(List<ParticipantRow> base) {
        if (base.isEmpty()) {
            return base;
        }
        List<Long> ids = base.stream().map(ParticipantRow::id).toList();
        String in = String.join(",", Collections.nCopies(ids.size(), "?"));
        Map<Long, List<LocalDate>> days = new HashMap<>();
        jdbc.query("SELECT participant_id, camp_date FROM participant_attendance WHERE participant_id IN (" + in
                + ") ORDER BY camp_date", rs -> {
            days.computeIfAbsent(rs.getLong(1), k -> new ArrayList<>()).add(rs.getObject(2, LocalDate.class));
        }, ids.toArray());
        Map<Long, List<Night>> nights = new LinkedHashMap<>();
        Map<Long, String> pools = new HashMap<>();
        jdbc.query("""
                SELECT n.participant_id, n.night_date, n.status, n.pool_code,
                       CASE WHEN r.id IS NULL THEN NULL ELSE CONCAT(bd.name, ', ', f.name, ', ', r.room_code) END
                  FROM participant_accommodation_night n
                  LEFT JOIN room_allocation a ON a.active_accommodation_night_id = n.id
                  LEFT JOIN room r ON r.id = a.room_id
                  LEFT JOIN floor f ON f.id = r.floor_id
                  LEFT JOIN building bd ON bd.id = f.building_id
                 WHERE n.status <> 'CANCELLED' AND n.participant_id IN (""" + in + ") ORDER BY n.night_date", rs -> {
            long pid = rs.getLong(1);
            nights.computeIfAbsent(pid, k -> new ArrayList<>())
                    .add(new Night(rs.getObject(2, LocalDate.class), rs.getString(3), rs.getString(5)));
            pools.putIfAbsent(pid, rs.getString(4));
        }, ids.toArray());
        return base.stream().map(r -> new ParticipantRow(r.id(), r.fullName(), r.age(), r.ageCategory(), r.gender(),
                r.churchName(), r.place(), r.status(), r.bookingReference(), r.bookingStatus(), days.getOrDefault(r.id(), List.of()),
                nights.containsKey(r.id()) ? r.accommodationType() : null, pools.get(r.id()),
                nights.getOrDefault(r.id(), List.of()), r.possibleDuplicate())).toList();
    }

    static String orderBy(String sort) {
        String key = "name";
        String dir = "ASC";
        if (sort != null && !sort.isBlank()) {
            String[] parts = sort.split(",");
            key = parts[0].strip();
            dir = parts.length > 1 && parts[1].strip().equalsIgnoreCase("desc") ? "DESC" : "ASC";
        }
        String column = SORTS.get(key);
        if (column == null) {
            throw invalid("sort", "Unknown sort");
        }
        return " ORDER BY " + column + " " + dir + ", p.id " + dir;
    }

    private static String oneOf(String field, String value, Set<String> allowed) {
        String v = value.toUpperCase(Locale.ROOT);
        if (!allowed.contains(v)) {
            throw invalid(field, "Unknown value");
        }
        return v;
    }

    private static String like(String s) {
        return s.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private static BusinessException invalid(String field, String message) {
        return new BusinessException(ErrorCode.VALIDATION_ERROR, ErrorCode.VALIDATION_ERROR.defaultMessage(),
                Map.of(field, message));
    }
}
