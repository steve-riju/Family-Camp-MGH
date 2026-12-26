package com.family.camp.report;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;
import com.family.camp.booking.DuplicateService;
import com.family.camp.config.AppProperties;
import com.family.camp.report.ReportDtos.Catalog;
import com.family.camp.report.ReportDtos.Column;
import com.family.camp.report.ReportDtos.Report;
import com.family.camp.report.ReportDtos.ReportInfo;
import com.family.camp.report.ReportDtos.Section;
import com.family.camp.report.ReportDtos.Stat;

/**
 * docs/12 reports, read straight from the database with the docs/12 §5 rules: unpaid bookings never count (A8),
 * attendance by participant-day, accommodation by participant-night, collections only from verified (captured)
 * payments, net collections = verified + manual collections − completed refunds, and price snapshots for amounts.
 * One read-only transaction per report so every section sees the same data.
 */
@Service
public class ReportService {

    /** Per section; more rows are cut with a note (same on screen and in exports). */
    static final int MAX_ROWS = 5000;
    private static final DateTimeFormatter DAY_TITLE = DateTimeFormatter.ofPattern("EEEE d MMM yyyy", Locale.ENGLISH);

    /** Accommodation label from pool code. */
    private static final String POOL_LABEL = "CASE %s WHEN 'FAMILY' THEN 'Bed, family room' "
            + "WHEN 'MALE' THEN 'Mat, men''s dormitory' ELSE 'Mat, women''s dormitory' END";
    private static final String PARTICIPANT_ACCOMMODATION = "CASE WHEN p.accommodation_type = 'BED' THEN 'Bed, family room' "
            + "WHEN p.accommodation_type = 'MAT' AND p.mat_dormitory = 'FEMALE' THEN 'Mat, women''s dormitory' "
            + "WHEN p.accommodation_type = 'MAT' THEN 'Mat, men''s dormitory' ELSE '' END";
    private static final String AGE_LABEL = "CASE p.age_category WHEN 'CHILD' THEN 'Child' ELSE 'Adult' END";

    private final JdbcTemplate jdbc;
    private final DuplicateService duplicateService;
    private final Clock clock;
    private final ZoneId zone;

    public ReportService(JdbcTemplate jdbc, Clock clock, AppProperties props, DuplicateService duplicateService) {
        this.duplicateService = duplicateService;
        this.jdbc = jdbc;
        this.clock = clock;
        this.zone = props.businessZone();
    }

    @Transactional(readOnly = true)
    public Catalog catalog() {
        List<ReportInfo> list = Arrays.stream(ReportType.values())
                .map(t -> new ReportInfo(t.code(), t.title(), t.group(), t.description(), t.filters())).toList();
        return new Catalog(list, days(), nights());
    }

    @Transactional(readOnly = true)
    public Report run(String code, ReportFilters filters) {
        ReportType type = ReportType.of(code).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Report not found"));
        ReportFilters f = filters.validFor(type, days(), nights());
        Report body = switch (type) {
            case SUMMARY -> summary(f);
            case REGISTRATIONS -> registrations(f);
            case ATTENDANCE -> attendance(f);
            case CHURCHES -> churches(f);
            case AGES -> ages(f);
            case ACCOMMODATION -> accommodation(f);
            case ROOMS -> rooms(f);
            case STAY -> stay(f);
            case ALLOCATIONS -> allocations(f);
            case DUPLICATES -> duplicates();
            case PAYMENTS -> payments(f);
            case SUBSIDIES -> subsidies(f);
            case REFUNDS -> refunds(f);
            case GIFTS -> gifts(f);
            case AUDIT -> audit(f);
        };
        return new Report(type.code(), type.title(), type.description(),
                OffsetDateTime.now(clock).atZoneSameInstant(zone).toOffsetDateTime(), f.describe(type), body.notes(),
                body.stats(), body.sections().stream().map(ReportService::publicKeys).toList());
    }

    /** Drops the internal code:/mask: key prefixes once the values are converted. */
    private static Section publicKeys(Section s) {
        List<Column> columns = s.columns().stream()
                .map(c -> new Column(c.key().replaceFirst("^(code|mask):", ""), c.label(), c.type(), c.total())).toList();
        return new Section(s.title(), s.note(), columns, s.rows(), s.totals(), s.truncated());
    }

    // ================================================================ people

    private Report summary(ReportFilters f) {
        Where w = new Where().and("b.booking_status IN " + f.statusSql());
        created(w, "b.created_at", f);
        String counts = """
                 FROM booking b LEFT JOIN (SELECT p.booking_id, COUNT(*) AS n, SUM(p.age_category = 'ADULT') AS adults,
                                                  SUM(p.age_category = 'CHILD') AS children
                                             FROM participant p JOIN booking bb ON bb.id = p.booking_id
                                            WHERE p.participant_status = 'ACTIVE' OR bb.booking_status = 'CANCELLED'
                                            GROUP BY p.booking_id) pc ON pc.booking_id = b.id""";
        String measures = ", COUNT(*), COALESCE(SUM(pc.n), 0), COALESCE(SUM(pc.adults), 0), "
                + "COALESCE(SUM(pc.children), 0), COALESCE(SUM(b.payable_total_paise), 0)";
        List<Column> tail = List.of(intCol("Bookings"), intCol("Participants"), intCol("Adults"), intCol("Children"),
                money("Payable", true));

        Section byStatus = section("By booking status", null, cols(code("Booking status"), tail),
                "SELECT b.booking_status" + measures + counts + w.sql()
                        + " GROUP BY b.booking_status ORDER BY FIELD(b.booking_status, 'CONFIRMED', 'PAYMENT_REVIEW', 'CANCELLED')",
                w.args());
        Section byPayment = section("By payment status", null, cols(code("Payment status"), tail),
                "SELECT b.payment_status" + measures + counts + w.sql() + " GROUP BY b.payment_status ORDER BY 2 DESC",
                w.args());
        String day = "DATE(CONVERT_TZ(b.created_at, '+00:00', '" + offset() + "'))";
        Section byDate = section("By registration date (IST)", null, cols(date("Date"), tail),
                "SELECT " + day + measures + counts + w.sql() + " GROUP BY " + day + " ORDER BY 1", w.args());
        List<Object> t = byStatus.totals();
        List<Stat> stats = List.of(new Stat("Bookings", (Long) t.get(1), "int"), new Stat("Participants", (Long) t.get(2), "int"),
                new Stat("Adults", (Long) t.get(3), "int"), new Stat("Children", (Long) t.get(4), "int"),
                new Stat("Payable", (Long) t.get(5), "money"));
        return body(List.of("Unpaid bookings are never counted. Amounts are the payable totals of the current price revision."),
                stats, byStatus, byPayment, byDate);
    }

    private Report registrations(ReportFilters f) {
        List<LocalDate> days = days();
        StringBuilder select = new StringBuilder("SELECT p.full_name, p.entered_age, " + AGE_LABEL
                + ", p.gender, p.church_name, p.place, b.public_reference, b.booking_status");
        List<Object> args = new ArrayList<>();
        List<Column> columns = new ArrayList<>(List.of(text("Name"), intCol("Age", false), text("Age group"),
                code("Gender"), text("Church"), text("Place"), text("Booking"), code("Booking status")));
        for (LocalDate d : days) {
            select.append(", CASE WHEN EXISTS (SELECT 1 FROM participant_attendance a WHERE a.participant_id = p.id "
                    + "AND a.camp_date = ?) THEN 'Yes' ELSE '' END");
            args.add(d);
            columns.add(text(d.format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH))));
        }
        select.append(", ").append(PARTICIPANT_ACCOMMODATION).append("""
                , (SELECT GROUP_CONCAT(DATE_FORMAT(n.night_date, '%e %b') ORDER BY n.night_date SEPARATOR ', ')
                     FROM participant_accommodation_night n WHERE n.participant_id = p.id AND n.status <> 'CANCELLED'),
                  p.accommodation_preference""");
        columns.add(text("Accommodation"));
        columns.add(text("Nights"));
        columns.add(text("Preference"));
        Where w = participantWhere(f);
        created(w, "b.created_at", f);
        args.addAll(w.args());
        Section s = section("Participants", null, columns, select + " FROM participant p JOIN booking b ON b.id = p.booking_id"
                + w.sql() + " ORDER BY b.public_reference, p.sort_order", args);
        return body(List.of("Personal data: share exports only with people who need them."),
                List.of(new Stat("Participants", s.rows().size(), "int")), s);
    }

    private Report attendance(ReportFilters f) {
        List<Section> sections = new ArrayList<>();
        List<Stat> stats = new ArrayList<>();
        for (LocalDate d : f.day() == null ? days() : List.of(f.day())) {
            Where w = participantWhere(f).and("EXISTS (SELECT 1 FROM participant_attendance a WHERE a.participant_id = p.id "
                    + "AND a.camp_date = ?)", d);
            Section s = section(d.format(DAY_TITLE), null, List.of(text("Name"), text("Age group"), text("Church"),
                    text("Place"), text("Booking"), code("Booking status")),
                    "SELECT p.full_name, " + AGE_LABEL + ", p.church_name, p.place, b.public_reference, b.booking_status"
                            + " FROM participant p JOIN booking b ON b.id = p.booking_id" + w.sql()
                            + " ORDER BY p.full_name, b.public_reference",
                    w.args());
            sections.add(s);
            stats.add(new Stat(d.format(DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH)), s.rows().size(), "int"));
        }
        return new Report(null, null, null, null, null,
                List.of("One person appears in every day they attend. Counts are participant-days."), stats, sections);
    }

    private Report churches(ReportFilters f) {
        Where w = participantWhere(f);
        String norm = "LOWER(TRIM(REGEXP_REPLACE(%s, '[[:space:]]+', ' ')))";
        Section s = section("Churches and places", null, List.of(text("Church"), text("Place"), intCol("Bookings"),
                intCol("Participants"), intCol("Adults"), intCol("Children"), intCol("Spellings", false)),
                "SELECT MIN(p.church_name), MIN(p.place), COUNT(DISTINCT b.id), COUNT(*), SUM(p.age_category = 'ADULT'), "
                        + "SUM(p.age_category = 'CHILD'), COUNT(DISTINCT CAST(p.church_name AS BINARY), CAST(p.place AS BINARY))"
                        + " FROM participant p JOIN booking b ON b.id = p.booking_id" + w.sql()
                        + " GROUP BY " + norm.formatted("p.church_name") + ", " + norm.formatted("p.place")
                        + " ORDER BY 4 DESC, 1",
                w.args());
        return body(List.of("Names are grouped ignoring capital letters and extra spaces only; similar spellings are not "
                + "merged. Spellings above 1 means the same church and place was typed in different ways."),
                List.of(new Stat("Churches and places", s.rows().size(), "int")), s);
    }

    private Report ages(ReportFilters f) {
        Where w = participantWhere(f);
        Section overall = section("Overall", null, List.of(text("Age group"), intCol("Participants")),
                "SELECT CASE p.age_category WHEN 'CHILD' THEN 'Children (12 and under)' ELSE 'Adults (13 and over)' END, COUNT(*)"
                        + " FROM participant p JOIN booking b ON b.id = p.booking_id" + w.sql()
                        + " GROUP BY p.age_category ORDER BY p.age_category",
                w.args());
        Section byDay = section("By camp day", "Participant-days: one person counts on each day they attend.",
                List.of(date("Day"), intCol("Adults"), intCol("Children"), intCol("Total")),
                "SELECT a.camp_date, SUM(p.age_category = 'ADULT'), SUM(p.age_category = 'CHILD'), COUNT(*)"
                        + " FROM participant_attendance a JOIN participant p ON p.id = a.participant_id"
                        + " JOIN booking b ON b.id = p.booking_id" + w.sql() + " GROUP BY a.camp_date ORDER BY a.camp_date",
                w.args());
        List<Stat> stats = new ArrayList<>();
        overall.rows().forEach(r -> stats.add(new Stat((String) r.get(0), (Long) r.get(1), "int")));
        return body(List.of("Age is entered by the person booking. The group uses the age entered at booking: "
                + "12 and under is a child."), stats, overall, byDay);
    }

    // ================================================================ accommodation

    private Report accommodation(ReportFilters f) {
        Where w = new Where();
        if (f.night() != null) {
            w.and("ip.night_date = ?", f.night());
        }
        Section s = section("By night and type", null, List.of(date("Night"), text("Accommodation"), intCol("Stock"),
                intCol("Paid places"), intCol("Under review"), intCol("Held at checkout"), intCol("Paid, no room"),
                intCol("Allocated"), intCol("Cancelled"), intCol("Room changes"), intCol("Available"), text("Counters match")),
                "SELECT ip.night_date, " + POOL_LABEL.formatted("ip.pool_code") + """
                        , ip.total_quantity, COALESCE(d.paid, 0), COALESCE(d.review, 0), ip.held_quantity,
                          ip.paid_unallocated_quantity, ip.allocated_quantity, COALESCE(d.cancelled, 0),
                          COALESCE(rl.released, 0), ip.available_quantity, IF(rc.is_consistent, 'Yes', 'No')
                          FROM inventory_pool ip
                          JOIN v_inventory_reconciliation rc ON rc.pool_id = ip.id
                          LEFT JOIN (SELECT night_date, accommodation_type, pool_code,
                                            SUM(status IN ('CONFIRMED','PAYMENT_REVIEW')) AS paid,
                                            SUM(status = 'PAYMENT_REVIEW') AS review, SUM(status = 'CANCELLED') AS cancelled
                                       FROM participant_accommodation_night GROUP BY night_date, accommodation_type, pool_code) d
                                 ON d.night_date = ip.night_date AND d.accommodation_type = ip.accommodation_type
                                AND d.pool_code = ip.pool_code
                          LEFT JOIN (SELECT night_date, accommodation_type, pool_code, COUNT(*) AS released
                                       FROM room_allocation WHERE status = 'RELEASED'
                                      GROUP BY night_date, accommodation_type, pool_code) rl
                                 ON rl.night_date = ip.night_date AND rl.accommodation_type = ip.accommodation_type
                                AND rl.pool_code = ip.pool_code""" + w.sql()
                        + " ORDER BY ip.night_date, FIELD(ip.pool_code, 'FAMILY', 'MALE', 'FEMALE')",
                w.args());
        return body(List.of("Counted in participant-nights: a person staying both nights counts twice.",
                "Paid places = confirmed + under review. Held at checkout = unpaid 5-minute holds. "
                        + "Available = stock − held − paid without a room − allocated.",
                "Room changes counts room assignments that were moved or removed. "
                        + "Counters match = No means the stored counters differ from the bookings; check before allocating."),
                List.of(), s);
    }

    private Report rooms(ReportFilters f) {
        Where w = new Where().and("(r.active OR o.beds_allocated + o.mats_allocated > 0)");
        if (f.night() != null) {
            w.and("o.night_date = ?", f.night());
        }
        if (f.q() != null) {
            w.and("(bd.name LIKE ? OR r.room_code LIKE ? OR f.name LIKE ?)", like(f.q()), like(f.q()), like(f.q()));
        }
        Section s = section("Rooms by night", null, List.of(text("Building"), text("Floor"), text("Room"),
                text("Room type"), date("Night"), intCol("Capacity"), intCol("Bed stock"), intCol("Mat stock"),
                intCol("Beds used"), intCol("Mats used"), intCol("Places left"), text("Issue")),
                "SELECT bd.name, f.name, r.room_code, CASE r.gender_policy WHEN 'FAMILY' THEN 'Family room' "
                        + "WHEN 'MALE' THEN 'Men''s dormitory' ELSE 'Women''s dormitory' END, o.night_date, "
                        + "r.physical_capacity, r.bed_stock, r.mat_stock, o.beds_allocated, o.mats_allocated, "
                        + "GREATEST(LEAST(r.physical_capacity - o.beds_allocated - o.mats_allocated, "
                        + "GREATEST(o.beds_remaining, 0) + GREATEST(o.mats_remaining, 0)), 0), "
                        + "CONCAT_WS(', ', IF(r.active, NULL, 'Inactive room in use'), "
                        + "IF(o.beds_allocated > r.bed_stock OR o.mats_allocated > r.mat_stock, 'Over stock', NULL), "
                        + "IF(o.beds_allocated + o.mats_allocated > r.physical_capacity, 'Over capacity', NULL))"
                        + " FROM v_room_occupancy o JOIN room r ON r.id = o.room_id JOIN floor f ON f.id = r.floor_id"
                        + " JOIN building bd ON bd.id = f.building_id" + w.sql()
                        + " ORDER BY bd.sort_order, bd.name, f.sort_order, f.name, r.room_code, o.night_date",
                w.args());
        long issues = s.rows().stream().filter(r -> r.get(11) != null && !r.get(11).toString().isEmpty()).count();
        return body(List.of("One person uses one place (bed or mat). Places left respects both the room's physical "
                + "capacity and its bed and mat stock."),
                List.of(new Stat("Room-nights", s.rows().size(), "int"), new Stat("Rooms with issues", issues, "int")), s);
    }

    private Report stay(ReportFilters f) {
        Where w = participantWhere(f).and("n.status IN ('CONFIRMED','PAYMENT_REVIEW')");
        String per = "SELECT p.id, n.pool_code, p.age_category, COUNT(*) AS nights FROM participant_accommodation_night n"
                + " JOIN participant p ON p.id = n.participant_id JOIN booking b ON b.id = p.booking_id" + w.sql()
                + " GROUP BY p.id, n.pool_code, p.age_category";
        List<Column> counts = List.of(intCol("One night"), intCol("Both nights"), intCol("Participants"));
        Section byType = section("By accommodation type", null, cols(text("Accommodation"), counts),
                "SELECT " + POOL_LABEL.formatted("x.pool_code") + ", SUM(x.nights = 1), SUM(x.nights >= 2), COUNT(*) FROM ("
                        + per + ") x GROUP BY x.pool_code ORDER BY FIELD(x.pool_code, 'FAMILY', 'MALE', 'FEMALE')",
                w.args());
        List<Column> withAge = new ArrayList<>(List.of(text("Accommodation"), text("Age group")));
        withAge.addAll(counts);
        Section byAge = section("By accommodation type and age group", null, withAge,
                "SELECT " + POOL_LABEL.formatted("x.pool_code") + ", CASE x.age_category WHEN 'CHILD' THEN 'Child' "
                        + "ELSE 'Adult' END, SUM(x.nights = 1), SUM(x.nights >= 2), COUNT(*) FROM (" + per + ") x"
                        + " GROUP BY x.pool_code, x.age_category ORDER BY FIELD(x.pool_code, 'FAMILY', 'MALE', 'FEMALE'), "
                        + "x.age_category",
                w.args());
        List<Object> t = byType.totals();
        return body(List.of("Based on paid accommodation nights, not on attendance days."),
                List.of(new Stat("One night", (Long) t.get(1), "int"), new Stat("Both nights", (Long) t.get(2), "int")),
                byType, byAge);
    }

    private Report allocations(ReportFilters f) {
        String pool = f.accommodation() == null ? null : switch (f.accommodation()) {
            case "BED" -> "FAMILY";
            case "MAT_MALE" -> "MALE";
            case "MAT_FEMALE" -> "FEMALE";
            default -> "NONE";
        };
        Where aw = new Where().and("a.status = 'ACTIVE'");
        Where ww = new Where();
        if (f.night() != null) {
            aw.and("a.night_date = ?", f.night());
            ww.and("q.night_date = ?", f.night());
        }
        if (pool != null) {
            aw.and("a.pool_code = ?", pool);
            ww.and("q.pool_code = ?", pool);
        }
        if (f.q() != null) {
            String l = like(f.q());
            aw.and("(p.full_name LIKE ? OR b.public_reference LIKE ? OR r.room_code LIKE ? OR bd.name LIKE ?)", l, l, l, l);
            ww.and("(p.full_name LIKE ? OR q.public_reference LIKE ?)", l, l);
        }
        Section rooms = section("Room list", null, List.of(text("Building"), text("Floor"), text("Room"), date("Night"),
                text("Name"), text("Age group"), code("Gender"), text("Accommodation"), text("Booking"), text("Church"),
                text("Place")),
                "SELECT bd.name, f.name, r.room_code, a.night_date, p.full_name, " + AGE_LABEL + ", p.gender, "
                        + POOL_LABEL.formatted("a.pool_code") + ", b.public_reference, p.church_name, p.place"
                        + " FROM room_allocation a JOIN room r ON r.id = a.room_id JOIN floor f ON f.id = r.floor_id"
                        + " JOIN building bd ON bd.id = f.building_id JOIN participant p ON p.id = a.participant_id"
                        + " JOIN booking b ON b.id = p.booking_id" + aw.sql()
                        + " ORDER BY bd.sort_order, bd.name, f.sort_order, f.name, r.room_code, a.night_date, p.full_name",
                aw.args());
        Section waiting = section("Waiting for a room", "Paid, confirmed nights with no room yet.", List.of(date("Night"),
                text("Accommodation"), text("Name"), text("Age group"), code("Gender"), text("Booking"), text("Church"),
                text("Place"), text("Preference")),
                "SELECT q.night_date, " + POOL_LABEL.formatted("q.pool_code") + ", p.full_name, " + AGE_LABEL
                        + ", p.gender, q.public_reference, p.church_name, p.place, p.accommodation_preference"
                        + " FROM v_unallocated_queue q JOIN participant p ON p.id = q.participant_id" + ww.sql()
                        + " ORDER BY q.night_date, FIELD(q.pool_code, 'FAMILY', 'MALE', 'FEMALE'), q.public_reference, p.sort_order",
                ww.args());
        return body(List.of("Personal data: share exports only with people who need them."),
                List.of(new Stat("Nights with a room", rooms.rows().size(), "int"),
                        new Stat("Nights waiting", waiting.rows().size(), "int")),
                rooms, waiting);
    }

    private Report duplicates() {
        List<List<Object>> rows = new ArrayList<>();
        int group = 0;
        int people = 0;
        for (List<DuplicateService.Person> g : duplicateService.groups()) {
            group++;
            for (DuplicateService.Person p : g) {
                people++;
                rows.add(java.util.Arrays.asList((long) group, p.name(), (long) p.age(), p.church(), p.place(), p.reference(),
                        label(p.bookingStatus()), p.registeredAt() == null ? null
                                : p.registeredAt().atOffset(java.time.ZoneOffset.UTC).atZoneSameInstant(zone).toOffsetDateTime()));
            }
        }
        Section s = fixed("Possible duplicates", "Each group may be one person registered more than once. Check the bookings; "
                + "mark pairs as not a duplicate on the booking page.", List.of(intCol("Group", false), text("Name"),
                        intCol("Age", false), text("Church"), text("Place"), text("Booking"), text("Booking status"),
                        datetime("Registered")), rows);
        return body(List.of("Personal data: share exports only with people who need them."),
                List.of(new Stat("Groups", group, "int"), new Stat("Participants", people, "int")), s);
    }

    // ================================================================ money

    private Report payments(ReportFilters f) {
        Where w = new Where().and("b.booking_status <> 'PENDING_PAYMENT'");
        created(w, "t.created_at", f);
        if (f.q() != null) {
            w.and("(b.public_reference LIKE ? OR t.provider_payment_id LIKE ? OR po.provider_order_id LIKE ?)",
                    like(f.q()), like(f.q()), like(f.q()));
        }
        Section s = section("Payments", null, List.of(text("Booking"), code("Booking status"), money("Payable", false),
                masked("Razorpay order"), masked("Razorpay payment"), code("Payment status"), money("Amount", false),
                text("Currency"), code("Method"), code("First verified by"), code("Webhook"), code("Reconciliation"),
                code("Result"), code("Review reason"), code("Review status"), datetime("Paid or failed at")),
                """
                SELECT b.public_reference, b.booking_status, b.payable_total_paise, po.provider_order_id,
                       t.provider_payment_id, t.status, t.amount_paise, t.currency, t.method, t.first_verified_via,
                       COALESCE((SELECT w.processing_status FROM payment_webhook_event w
                                  WHERE w.provider_payment_id = t.provider_payment_id AND w.signature_valid
                                  ORDER BY w.id DESC LIMIT 1), 'NOT_RECEIVED'),
                       (SELECT l.outcome FROM payment_reconciliation_log l WHERE l.payment_order_id = po.id
                         ORDER BY l.id DESC LIMIT 1),
                       t.application_result,
                       (SELECT c.reason FROM payment_review_case c WHERE c.payment_transaction_id = t.id ORDER BY c.id DESC LIMIT 1),
                       (SELECT c.status FROM payment_review_case c WHERE c.payment_transaction_id = t.id ORDER BY c.id DESC LIMIT 1),
                       COALESCE(t.captured_at, t.failed_at, t.created_at)
                  FROM payment_transaction t
                  JOIN payment_order po ON po.id = t.payment_order_id
                  JOIN booking b ON b.id = t.booking_id""" + w.sql() + " ORDER BY t.id DESC",
                w.args());
        long captured = 0;
        long capturedCount = 0;
        long failed = 0;
        long exceptions = 0;
        for (List<Object> r : s.rows()) {
            if ("Captured".equals(r.get(5))) {
                captured += (Long) r.get(6);
                capturedCount++;
            } else if ("Failed".equals(r.get(5))) {
                failed++;
            }
            Object result = r.get(12);
            if (result != null && !"Confirmed".equals(result) && !"Confirmed late rereserved".equals(result)) {
                exceptions++;
            }
        }
        return body(List.of("Razorpay references are masked. Payments on unpaid bookings that never completed are not shown (A8).",
                "Collections count only captured payments verified with Razorpay, never browser callbacks alone."),
                List.of(new Stat("Captured payments", capturedCount, "int"), new Stat("Captured amount", captured, "money"),
                        new Stat("Failed attempts", failed, "int"), new Stat("Needing review", exceptions, "int")),
                s);
    }

    private Report subsidies(ReportFilters f) {
        String status = "b.booking_status IN " + f.statusSql();
        Map<String, Object> booked = jdbc.queryForMap("""
                SELECT COALESCE(SUM(registration_total_paise), 0) AS reg, COALESCE(SUM(accommodation_gross_paise), 0) AS gross,
                       COALESCE(SUM(accommodation_subsidy_paise), 0) AS subsidy, COALESCE(SUM(payable_total_paise), 0) AS payable,
                       COALESCE(SUM(accommodation_subsidy_waived_paise), 0) AS waived, COALESCE(SUM(gift_paise), 0) AS gift,
                       COALESCE(SUM(subsidy_opt_out), 0) AS opted_out,
                       COALESCE(SUM(gift_paise > 0), 0) AS gifts
                  FROM booking b WHERE """ + " " + status);
        long reg = num(booked.get("reg"));
        long gross = num(booked.get("gross"));
        long subsidy = num(booked.get("subsidy"));
        long payable = num(booked.get("payable"));
        long waived = num(booked.get("waived"));
        long gift = num(booked.get("gift"));
        List<Column> moneyCols = List.of(text("Item"), money("Amount", false), text("Basis"));
        Section bookedSection = fixed("Booked amounts", "Bookings matching the filter, current price revision.", moneyCols,
                List.of(row("Registration fees", reg, "Booked"), row("Accommodation (gross)", gross, "Booked"),
                        row("MGH subsidy", subsidy, "Booked"), row("Subsidy waived by families", waived, "Booked"),
                        row("Accommodation (net)", gross - subsidy, "Booked"), row("Gift offerings", gift, "Booked"),
                        row("Total payable", payable, "Booked")));
        Section support = fixed("Voluntary support",
                "Families who paid the full accommodation amount without the MGH subsidy, and gift offerings. Gift offerings "
                        + "are never refunded, so a cancelled booking keeps its gift.",
                List.of(text("Item"), intCol("Count")),
                List.of(List.of("Bookings paying the full accommodation amount", num(booked.get("opted_out"))),
                        List.of("Bookings with a gift offering", num(booked.get("gifts")))));

        long online = num(jdbc.queryForObject(
                "SELECT COALESCE(SUM(amount_paise), 0) FROM payment_transaction WHERE status = 'CAPTURED'", Long.class));
        long manual = num(jdbc.queryForObject("SELECT COALESCE(SUM(amount_paise), 0) FROM manual_collection", Long.class));
        long refundPending = num(jdbc.queryForObject(
                "SELECT COALESCE(SUM(amount_paise), 0) FROM refund_record WHERE status = 'PENDING'", Long.class));
        long refundDone = num(jdbc.queryForObject(
                "SELECT COALESCE(SUM(amount_paise), 0) FROM refund_record WHERE status = 'PROCESSED'", Long.class));
        long net = online + manual - refundDone;
        Section moneySection = fixed("Money received and refunded",
                "All bookings, including cancelled ones; not affected by the booking filter.", moneyCols,
                List.of(row("Verified online payments (Razorpay)", online, "Paid"),
                        row("Manual collections", manual, "Paid"),
                        row("Refunds recorded, not yet paid out", refundPending, "Refund pending"),
                        row("Refunds paid out", refundDone, "Refunded"),
                        row("Net collections", net, "Paid minus refunded")));

        Map<String, Object> bal = jdbc.queryForMap("""
                SELECT COALESCE(SUM(GREATEST(balance_paise, 0)), 0) AS owed, COALESCE(SUM(GREATEST(-balance_paise, 0)), 0) AS back
                  FROM v_booking_financials""");
        Map<String, Object> settle = jdbc.queryForMap("""
                SELECT COALESCE(SUM(CASE WHEN settlement_status = 'PENDING_COLLECTION' THEN difference_paise END), 0) AS collect,
                       COALESCE(SUM(CASE WHEN settlement_status = 'PENDING_REFUND' THEN -difference_paise END), 0) AS refund
                  FROM booking_modification""");
        Section balances = fixed("Balances", "From each booking's payable total, payments, collections and paid-out refunds.",
                moneyCols, List.of(row("Still to collect from families", num(bal.get("owed")), "Outstanding"),
                        row("Still to pay back to families", num(bal.get("back")), "Outstanding"),
                        row("Admin changes awaiting collection", num(settle.get("collect")), "Pending settlement"),
                        row("Admin changes awaiting refund", num(settle.get("refund")), "Pending settlement")));

        Section byNight = section("Accommodation by night and type", "Current price revision of bookings matching the filter.",
                List.of(date("Night"), text("Type"), intCol("Nights"), money("Gross", true), money("Subsidy", true),
                        money("Subsidy waived", true), money("Net", true)),
                "SELECT l.night_date, CASE l.accommodation_type WHEN 'BED' THEN 'Bed' ELSE 'Mat' END, COUNT(*), "
                        + "SUM(l.gross_paise), SUM(l.subsidy_paise), SUM(l.subsidy_waived_paise), SUM(l.net_paise) FROM charge_line l"
                        + " JOIN participant_charge c ON c.id = l.participant_charge_id"
                        + " JOIN booking_price_snapshot s ON s.id = c.snapshot_id"
                        + " JOIN booking b ON b.id = s.booking_id AND s.revision_no = b.current_price_revision"
                        + " WHERE l.line_type = 'ACCOMMODATION' AND " + status
                        + " GROUP BY l.night_date, l.accommodation_type ORDER BY l.night_date, l.accommodation_type",
                List.of());
        return body(List.of("All amounts in rupees (INR). Only refunds marked as paid out reduce net collections."),
                List.of(new Stat("Total payable", payable, "money"), new Stat("MGH subsidy", subsidy, "money"),
                        new Stat("Subsidy waived", waived, "money"), new Stat("Gift offerings", gift, "money"),
                        new Stat("Net collections", net, "money"), new Stat("Still to collect", num(bal.get("owed")), "money")),
                bookedSection, support, moneySection, balances, byNight);
    }

    private Report refunds(ReportFilters f) {
        Where cw = new Where().and("b.booking_status = 'CANCELLED'");
        created(cw, "b.cancelled_at", f);
        if (f.q() != null) {
            cw.and("b.public_reference LIKE ?", like(f.q()));
        }
        Section cancelled = section("Cancelled bookings", null, List.of(text("Booking"), datetime("Cancelled at"),
                intCol("Participants"), money("Original payable", true), money("Received", true), money("Refunded", true),
                text("Reason")),
                """
                SELECT b.public_reference, b.cancelled_at, (SELECT COUNT(*) FROM participant p WHERE p.booking_id = b.id),
                       s1.payable_total_paise, fin.captured_paise + fin.collected_paise, fin.refunded_paise,
                       COALESCE((SELECT m.reason FROM booking_modification m WHERE m.booking_id = b.id
                                  AND m.modification_type = 'CANCEL_BOOKING' ORDER BY m.id DESC LIMIT 1),
                                (SELECT c.resolution_note FROM payment_review_case c WHERE c.booking_id = b.id
                                  AND c.resolution = 'REFUND_RECORDED' ORDER BY c.resolved_at DESC LIMIT 1))
                  FROM booking b
                  JOIN v_booking_financials fin ON fin.booking_id = b.id
                  JOIN booking_price_snapshot s1 ON s1.booking_id = b.id AND s1.revision_no = 1""" + cw.sql()
                        + " ORDER BY b.cancelled_at DESC",
                cw.args());

        Where pw = new Where().and("p.participant_status = 'CANCELLED'").and("b.booking_status <> 'CANCELLED'");
        created(pw, "p.cancelled_at", f);
        if (f.q() != null) {
            pw.and("(b.public_reference LIKE ? OR p.full_name LIKE ?)", like(f.q()), like(f.q()));
        }
        Section participants = section("Cancelled participants (booking still active)", null,
                List.of(text("Name"), text("Booking"), datetime("Cancelled at")),
                "SELECT p.full_name, b.public_reference, p.cancelled_at FROM participant p JOIN booking b ON b.id = p.booking_id"
                        + pw.sql() + " ORDER BY p.cancelled_at DESC",
                pw.args());

        Where rw = new Where();
        created(rw, "r.created_at", f);
        if (f.q() != null) {
            rw.and("(b.public_reference LIKE ? OR r.external_reference LIKE ?)", like(f.q()), like(f.q()));
        }
        Section refunds = section("Recorded refunds", null, List.of(text("Booking"), money("Amount", true), code("Status"),
                code("Method"), text("Reference"), text("Reason"), text("Recorded by"), datetime("Recorded at"),
                datetime("Paid out at")),
                "SELECT b.public_reference, r.amount_paise, r.status, r.refund_method, r.external_reference, r.reason, "
                        + "u.display_name, r.created_at, r.processed_at FROM refund_record r"
                        + " JOIN booking b ON b.id = r.booking_id JOIN admin_user u ON u.id = r.recorded_by" + rw.sql()
                        + " ORDER BY r.id DESC",
                rw.args());
        long pending = 0;
        long done = 0;
        for (List<Object> r : refunds.rows()) {
            if ("Processed".equals(r.get(2))) {
                done += (Long) r.get(1);
            } else {
                pending += (Long) r.get(1);
            }
        }
        return body(List.of("Refunds are paid outside the system (Razorpay dashboard, bank, UPI or cash) and recorded here. "
                + "No refund policy is configured yet, so eligibility is an admin decision for each case."),
                List.of(new Stat("Cancelled bookings", cancelled.rows().size(), "int"),
                        new Stat("Refunds pending", pending, "money"), new Stat("Refunds paid out", done, "money")),
                cancelled, participants, refunds);
    }

    /**
     * V14: standalone gift offerings and booking gifts, kept apart so neither is counted twice. Only verified payments
     * count as collected; pending, failed and not-completed offerings are counted but never added to money.
     */
    private Report gifts(ReportFilters f) {
        Where gw = new Where();
        created(gw, "COALESCE(g.paid_at, g.created_at)", f);
        if (f.q() != null) {
            gw.and("(g.receipt_number LIKE ? OR g.contributor_name LIKE ? OR g.contributor_email LIKE ? "
                    + "OR g.provider_payment_id LIKE ?)", like(f.q()), like(f.q()), like(f.q()), like(f.q()));
        }
        String status = "(" + com.family.camp.gift.AdminGiftOfferingService.DISPLAY_STATUS + ")";
        Map<String, Object> t = jdbc.queryForMap("""
                SELECT COALESCE(SUM(g.status = 'PAID'), 0) AS paid,
                       COALESCE(SUM(CASE WHEN g.status = 'PAID' THEN g.amount_paise END), 0) AS collected,
                       COALESCE(SUM(g.status IN ('CREATING','PENDING')), 0) AS pending,
                       COALESCE(SUM(g.status IN ('FAILED','CREATION_FAILED')), 0) AS failed,
                       COALESCE(SUM(g.status = 'EXPIRED'), 0) AS expired,
                       COALESCE(SUM(g.refund_status <> 'NONE'), 0) AS refunded_count,
                       COALESCE(SUM(g.refunded_paise), 0) AS refunded
                  FROM gift_offering g""" + gw.sql(), gw.args().toArray());
        Section standalone = section("Standalone gift offerings", "Offerings made from the website without a booking.",
                List.of(text("Receipt"), text("Contributor"), code("Status"), money("Amount offered", false),
                        money("Collected", true), money("Refunded", true), money("Net", true),
                        masked("Payment reference"), datetime("Paid at"), datetime("Created at")),
                "SELECT g.receipt_number, COALESCE(g.contributor_name, 'Anonymous'), " + status + ", g.amount_paise, "
                        + "CASE WHEN g.status = 'PAID' THEN g.amount_paise ELSE 0 END, g.refunded_paise, "
                        + "CASE WHEN g.status = 'PAID' THEN g.amount_paise - g.refunded_paise ELSE 0 END, "
                        + "g.provider_payment_id, g.paid_at, g.created_at FROM gift_offering g" + gw.sql()
                        + " ORDER BY COALESCE(g.paid_at, g.created_at) DESC, g.id DESC",
                gw.args());
        Section refundsSection = section("Standalone offering refunds",
                "Refunds recorded on the offerings above (paid outside the system).",
                List.of(text("Receipt"), money("Amount", true), code("Method"), text("Reference"), text("Reason"),
                        text("Recorded by"), datetime("Recorded at")),
                "SELECT g.receipt_number, r.amount_paise, r.refund_method, r.external_reference, r.reason, u.display_name, "
                        + "r.created_at FROM gift_offering_refund r JOIN gift_offering g ON g.id = r.gift_offering_id "
                        + "JOIN admin_user u ON u.id = r.recorded_by" + gw.sql() + " ORDER BY r.id DESC",
                gw.args());

        Where bw = new Where().and("b.gift_paise > 0")
                .and("b." + com.family.camp.dashboard.DashboardService.PAID_BOOKING.replace(" AND payment_status", " AND b.payment_status"));
        created(bw, "COALESCE(b.confirmed_at, b.created_at)", f);
        if (f.q() != null) {
            bw.and("b.public_reference LIKE ?", like(f.q()));
        }
        Section bookingGifts = section("Gift offerings with bookings",
                "Gifts added while registering; paid together with the booking and never refunded.",
                List.of(text("Booking"), code("Booking status"), money("Gift offering", true), datetime("Paid at")),
                "SELECT b.public_reference, b.booking_status, b.gift_paise, COALESCE(b.confirmed_at, b.created_at) "
                        + "FROM booking b" + bw.sql() + " ORDER BY COALESCE(b.confirmed_at, b.created_at) DESC",
                bw.args());
        long bookingCount = bookingGifts.rows().size();
        long bookingTotal = bookingGifts.rows().stream().mapToLong(r -> (Long) r.get(2)).sum();

        long collected = num(t.get("collected"));
        long refunded = num(t.get("refunded"));
        long net = collected - refunded;
        List<Column> sumCols = List.of(text("Source"), intCol("Successful"), money("Collected", true),
                money("Refunded", true), money("Net", true));
        List<List<Object>> sumRows = List.of(
                List.of("Standalone gift offerings", num(t.get("paid")), collected, refunded, net),
                List.of("Gift offerings with bookings", bookingCount, bookingTotal, 0L, bookingTotal));
        Section summary = new Section("By source", "The two sources are separate records and are never counted twice.",
                sumCols, sumRows, List.of("All gift offerings", num(t.get("paid")) + bookingCount, collected + bookingTotal,
                        refunded, net + bookingTotal), false);
        return body(List.of("Only payments verified with Razorpay count as collected. Pending, failed and not-completed "
                + "standalone offerings are counted but not added to any amount. Refunds are deducted from net.",
                "Dates: standalone offerings by verified payment time (else creation time); booking gifts by confirmation "
                        + "time (IST)."),
                List.of(new Stat("Successful offerings", num(t.get("paid")), "int"),
                        new Stat("Collected", collected, "money"),
                        new Stat("Pending offerings", num(t.get("pending")), "int"),
                        new Stat("Failed offerings", num(t.get("failed")), "int"),
                        new Stat("Not completed", num(t.get("expired")), "int"),
                        new Stat("Refunded offerings", num(t.get("refunded_count")), "int"),
                        new Stat("Refunded amount", refunded, "money"),
                        new Stat("Net collected", net, "money"),
                        new Stat("Booking gift offerings", bookingTotal, "money"),
                        new Stat("All gift offerings, net", net + bookingTotal, "money")),
                summary, standalone, refundsSection, bookingGifts);
    }

    // ================================================================ admin

    private Report audit(ReportFilters f) {
        Where w = new Where();
        created(w, "l.occurred_at", f);
        if (f.q() != null) {
            w.and("(l.action LIKE ? OR l.entity_type LIKE ? OR u.display_name LIKE ? OR u.username LIKE ? "
                    + "OR b.public_reference LIKE ?)", like(f.q().replace(' ', '_')), like(f.q()), like(f.q()), like(f.q()),
                    like(f.q()));
        }
        Section s = section("Admin actions", null, List.of(datetime("When"), text("By"), code("Action"), code("Module"),
                text("Target"), text("Booking"), text("Reason")),
                "SELECT l.occurred_at, COALESCE(u.display_name, LOWER(l.actor_type)), l.action, l.entity_type, l.entity_id, "
                        + "b.public_reference, l.reason FROM audit_log l LEFT JOIN admin_user u ON u.id = l.admin_user_id"
                        + " LEFT JOIN booking b ON b.id = l.booking_id" + w.sql() + " ORDER BY l.id DESC",
                w.args());
        return body(List.of("Newest first. Before and after values are kept in the audit log but not shown here."),
                List.of(new Stat("Actions", s.rows().size(), "int")), s);
    }

    // ================================================================ building blocks

    /** Participants of bookings matching the status filter; active participants unless cancelled bookings are asked for. */
    private Where participantWhere(ReportFilters f) {
        Where w = new Where().and("b.booking_status IN " + f.statusSql())
                .and("(p.participant_status = 'ACTIVE' OR b.booking_status = 'CANCELLED')");
        if (f.ageClass() != null) {
            w.and("p.age_category = ?", f.ageClass());
        }
        if (f.accommodation() != null) {
            switch (f.accommodation()) {
                case "BED" -> w.and("p.accommodation_type = 'BED'");
                case "MAT_MALE" -> w.and("p.accommodation_type = 'MAT' AND p.mat_dormitory = 'MALE'");
                case "MAT_FEMALE" -> w.and("p.accommodation_type = 'MAT' AND p.mat_dormitory = 'FEMALE'");
                default -> w.and("p.accommodation_type IS NULL");
            }
        }
        if (f.day() != null) {
            w.and("EXISTS (SELECT 1 FROM participant_attendance ad WHERE ad.participant_id = p.id AND ad.camp_date = ?)",
                    f.day());
        }
        if (f.q() != null) {
            w.and("(p.full_name LIKE ? OR p.church_name LIKE ? OR p.place LIKE ? OR b.public_reference LIKE ?)",
                    like(f.q()), like(f.q()), like(f.q()), like(f.q()));
        }
        return w;
    }

    /** from/to are IST calendar days, inclusive; the column holds UTC. */
    private void created(Where w, String column, ReportFilters f) {
        if (f.from() != null) {
            w.and(column + " >= ?", Timestamp.from(f.from().atStartOfDay(zone).toInstant()));
        }
        if (f.to() != null) {
            w.and(column + " < ?", Timestamp.from(f.to().plusDays(1).atStartOfDay(zone).toInstant()));
        }
    }

    private Section section(String title, String note, List<Column> columns, String sql, List<Object> args) {
        List<List<Object>> rows = jdbc.query(sql + " LIMIT " + (MAX_ROWS + 1), (rs, i) -> read(rs, columns), args.toArray());
        boolean truncated = rows.size() > MAX_ROWS;
        if (truncated) {
            rows = new ArrayList<>(rows.subList(0, MAX_ROWS));
        }
        return new Section(title, truncated ? "Showing the first " + MAX_ROWS + " rows. Narrow the filters to see the rest."
                : note, columns, rows, totals(columns, rows), truncated);
    }

    private static Section fixed(String title, String note, List<Column> columns, List<List<Object>> rows) {
        return new Section(title, note, columns, rows, null, false);
    }

    private static List<Object> totals(List<Column> columns, List<List<Object>> rows) {
        if (columns.stream().noneMatch(Column::total)) {
            return null;
        }
        List<Object> t = new ArrayList<>();
        for (int c = 0; c < columns.size(); c++) {
            if (columns.get(c).total()) {
                long sum = 0;
                for (List<Object> r : rows) {
                    sum += r.get(c) == null ? 0 : (Long) r.get(c);
                }
                t.add(sum);
            } else {
                t.add(c == 0 ? "Total" : null);
            }
        }
        return t;
    }

    private List<Object> read(ResultSet rs, List<Column> columns) throws SQLException {
        List<Object> row = new ArrayList<>(columns.size());
        for (int i = 0; i < columns.size(); i++) {
            Column c = columns.get(i);
            int idx = i + 1;
            row.add(switch (c.type()) {
                case "int", "money" -> {
                    long v = rs.getLong(idx);
                    yield rs.wasNull() ? (c.total() ? 0L : null) : v;
                }
                case "date" -> rs.getObject(idx, LocalDate.class);
                case "datetime" -> {
                    Timestamp ts = rs.getTimestamp(idx);
                    yield ts == null ? null : ts.toInstant().atZone(zone).toOffsetDateTime();
                }
                default -> {
                    String v = rs.getString(idx);
                    yield c.key().startsWith("code:") ? label(v) : c.key().startsWith("mask:") ? mask(v) : v;
                }
            });
        }
        return row;
    }

    private static Report body(List<String> notes, List<Stat> stats, Section... sections) {
        return new Report(null, null, null, null, null, notes, stats, List.of(sections));
    }

    private static List<Object> row(String item, long amount, String basis) {
        return List.of(item, amount, basis);
    }

    private static List<Column> cols(Column first, List<Column> rest) {
        List<Column> l = new ArrayList<>();
        l.add(first);
        l.addAll(rest);
        return l;
    }

    private static Column text(String label) {
        return new Column(key(label), label, "text", false);
    }

    /** A stored code shown as words: PAYMENT_REVIEW → "Payment review". */
    private static Column code(String label) {
        return new Column("code:" + key(label), label, "text", false);
    }

    /** A provider reference with only its prefix and last four characters shown. */
    private static Column masked(String label) {
        return new Column("mask:" + key(label), label, "text", false);
    }

    private static Column intCol(String label) {
        return intCol(label, true);
    }

    private static Column intCol(String label, boolean total) {
        return new Column(key(label), label, "int", total);
    }

    private static Column money(String label, boolean total) {
        return new Column(key(label), label, "money", total);
    }

    private static Column date(String label) {
        return new Column(key(label), label, "date", false);
    }

    private static Column datetime(String label) {
        return new Column(key(label), label, "datetime", false);
    }

    private static String key(String label) {
        return label.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "_").replaceAll("^_|_$", "");
    }

    static String label(String code) {
        if (code == null || code.isEmpty()) {
            return code;
        }
        String s = code.replace('_', ' ').toLowerCase(Locale.ROOT);
        return switch (s) {
            case "upi" -> "UPI";
            case "mgh" -> "MGH";
            default -> Character.toUpperCase(s.charAt(0)) + s.substring(1);
        };
    }

    /** "pay_N3k2PqR8xYz" → "pay_…8xYz" (docs/12 §6: provider identifiers masked). */
    static String mask(String ref) {
        if (ref == null || ref.length() <= 8) {
            return ref;
        }
        int us = ref.indexOf('_');
        String prefix = us > 0 && us < 8 ? ref.substring(0, us + 1) : "";
        return prefix + "\u2026" + ref.substring(ref.length() - 4);
    }

    private static String like(String q) {
        return "%" + q.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
    }

    private static long num(Object o) {
        return o == null ? 0 : ((Number) o).longValue();
    }

    private String offset() {
        return zone.getRules().getOffset(clock.instant()).getId();
    }

    private List<LocalDate> days() {
        return jdbc.queryForList("SELECT camp_date FROM camp_date ORDER BY camp_date", LocalDate.class);
    }

    private List<LocalDate> nights() {
        return jdbc.queryForList("SELECT night_date FROM camp_night ORDER BY night_date", LocalDate.class);
    }

    /** AND-joined WHERE clause with positional arguments. */
    static final class Where {
        private final StringBuilder sql = new StringBuilder();
        private final List<Object> args = new ArrayList<>();

        Where and(String clause, Object... values) {
            sql.append(sql.isEmpty() ? " WHERE " : " AND ").append(clause);
            args.addAll(Arrays.asList(values));
            return this;
        }

        String sql() {
            return sql.toString();
        }

        List<Object> args() {
            return args;
        }
    }
}
