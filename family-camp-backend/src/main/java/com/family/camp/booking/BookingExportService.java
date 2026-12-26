package com.family.camp.booking;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Clock;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Font;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.streaming.SXSSFWorkbook;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.family.camp.audit.AuditAction;
import com.family.camp.audit.AuditService;
import com.family.camp.booking.AdminBookingDtos.BookingRow;
import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;
import com.family.camp.config.AppProperties;
import com.family.camp.security.CurrentAdmin;

/**
 * XLSX export of the filtered booking list (docs/12 §4, §6): a Bookings sheet, a Participants sheet and an Export
 * info sheet with the generation time and filters. Contact details are masked unless explicitly requested; every
 * export is audited (REPORT_EXPORTED) with its filters and row counts. Text cells are neutralised against formula
 * injection.
 */
@Service
public class BookingExportService {

    /** Generous for one camp; refuse rather than build an unbounded file (docs/10 §8). */
    static final int MAX_BOOKINGS = 5000;
    private static final int IN_CHUNK = 500;
    private static final DateTimeFormatter FILE_STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm");

    private final AdminBookingService bookings;
    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final Clock clock;
    private final ZoneId zone;

    public BookingExportService(AdminBookingService bookings, JdbcTemplate jdbc, AuditService audit, Clock clock,
            AppProperties props) {
        this.bookings = bookings;
        this.jdbc = jdbc;
        this.audit = audit;
        this.clock = clock;
        this.zone = props.businessZone();
    }

    public record Export(String fileName, byte[] content, int bookings, int participants) {
    }

    @Transactional
    public Export export(BookingSearch search, String sort, boolean includeContact) {
        List<Map.Entry<Long, BookingRow>> rows = bookings.exportRows(search, sort, MAX_BOOKINGS + 1);
        if (rows.size() > MAX_BOOKINGS) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Too many bookings to export at once. Narrow the filters.",
                    Map.of("export", "More than " + MAX_BOOKINGS + " bookings match"));
        }
        List<Long> ids = rows.stream().map(Map.Entry::getKey).toList();
        Map<Long, String[]> contacts = includeContact ? contacts(ids) : Map.of();
        List<LocalDate> days = jdbc.queryForList("SELECT camp_date FROM camp_date ORDER BY camp_date", LocalDate.class);
        List<LocalDate> nights = jdbc.queryForList("SELECT night_date FROM camp_night ORDER BY night_date", LocalDate.class);
        List<ParticipantLine> participants = participants(ids);
        OffsetDateTime now = OffsetDateTime.now(clock).atZoneSameInstant(zone).toOffsetDateTime();

        byte[] content;
        try (SXSSFWorkbook wb = new SXSSFWorkbook(200)) {
            Styles st = new Styles(wb);
            writeBookings(wb, st, rows, contacts, includeContact);
            writeParticipants(wb, st, rows, participants, days, nights);
            writeInfo(wb, st, now, search, includeContact, rows.size(), participants.size());
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            wb.write(out);
            content = out.toByteArray();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }

        Map<String, Object> after = new LinkedHashMap<>();
        after.put("report", "BOOKINGS_XLSX");
        after.put("filters", search.describe());
        after.put("includeContact", includeContact);
        after.put("bookings", rows.size());
        after.put("participants", participants.size());
        audit.recordAdmin(AuditAction.REPORT_EXPORTED, "report", "bookings", null, null, after);

        return new Export("family-camp-bookings-" + now.format(FILE_STAMP) + ".xlsx", content, rows.size(), participants.size());
    }

    // ------------------------------------------------------------------ data

    record ParticipantLine(long bookingId, String name, int age, String category, String gender, String church, String place,
            String status, String accommodationType, String dorm, String preference, Set<LocalDate> attending,
            Map<LocalDate, String> nights) {
    }

    private Map<Long, String[]> contacts(List<Long> ids) {
        Map<Long, String[]> m = new HashMap<>();
        for (List<Long> chunk : chunks(ids)) {
            jdbc.query("SELECT id, primary_mobile, additional_mobile, email FROM booking WHERE id IN (" + marks(chunk) + ")",
                    rs -> {
                        m.put(rs.getLong(1), new String[] { rs.getString(2), rs.getString(3), rs.getString(4) });
                    }, chunk.toArray());
        }
        return m;
    }

    private List<ParticipantLine> participants(List<Long> ids) {
        List<ParticipantLine> out = new ArrayList<>();
        for (List<Long> chunk : chunks(ids)) {
            String in = marks(chunk);
            Map<Long, Set<LocalDate>> attending = new HashMap<>();
            jdbc.query("SELECT a.participant_id, a.camp_date FROM participant_attendance a JOIN participant p ON p.id = a.participant_id "
                    + "WHERE p.booking_id IN (" + in + ")",
                    rs -> {
                        attending.computeIfAbsent(rs.getLong(1), k -> new HashSet<>()).add(rs.getObject(2, LocalDate.class));
                    }, chunk.toArray());
            Map<Long, Map<LocalDate, String>> nights = new HashMap<>();
            jdbc.query("""
                    SELECT n.participant_id, n.night_date, n.status, CONCAT(bl.name, ' / ', f.name, ' / ', r.room_code)
                      FROM participant_accommodation_night n
                      JOIN participant p ON p.id = n.participant_id
                      LEFT JOIN room_allocation ra ON ra.active_accommodation_night_id = n.id
                      LEFT JOIN room r ON r.id = ra.room_id
                      LEFT JOIN floor f ON f.id = r.floor_id
                      LEFT JOIN building bl ON bl.id = f.building_id
                     WHERE n.status <> 'CANCELLED' AND p.booking_id IN (""" + in + ")",
                    rs -> {
                        String room = rs.getString(4);
                        String state = room != null ? room : switch (rs.getString(3)) {
                            case "CONFIRMED" -> "Awaiting room";
                            case "PAYMENT_REVIEW" -> "Payment under review";
                            default -> "Unpaid";
                        };
                        nights.computeIfAbsent(rs.getLong(1), k -> new HashMap<>()).put(rs.getObject(2, LocalDate.class), state);
                    }, chunk.toArray());
            jdbc.query("""
                    SELECT id, booking_id, full_name, entered_age, age_category, gender, church_name, place, participant_status,
                           accommodation_type, mat_dormitory, accommodation_preference
                      FROM participant WHERE booking_id IN (""" + in + ") ORDER BY booking_id, sort_order, id",
                    rs -> {
                        long pid = rs.getLong("id");
                        out.add(new ParticipantLine(rs.getLong("booking_id"), rs.getString("full_name"), rs.getInt("entered_age"),
                                rs.getString("age_category"), rs.getString("gender"), rs.getString("church_name"),
                                rs.getString("place"), rs.getString("participant_status"), rs.getString("accommodation_type"),
                                rs.getString("mat_dormitory"), rs.getString("accommodation_preference"),
                                attending.getOrDefault(pid, Set.of()), nights.getOrDefault(pid, Map.of())));
                    }, chunk.toArray());
        }
        return out;
    }

    private static List<List<Long>> chunks(List<Long> ids) {
        List<List<Long>> out = new ArrayList<>();
        for (int i = 0; i < ids.size(); i += IN_CHUNK) {
            out.add(ids.subList(i, Math.min(ids.size(), i + IN_CHUNK)));
        }
        return out;
    }

    private static String marks(List<Long> chunk) {
        return String.join(",", chunk.stream().map(x -> "?").toList());
    }

    // ------------------------------------------------------------------ sheets

    private void writeBookings(SXSSFWorkbook wb, Styles st, List<Map.Entry<Long, BookingRow>> rows,
            Map<Long, String[]> contacts, boolean includeContact) {
        List<String> headers = new ArrayList<>(List.of("Booking reference", "Booking status", "Payment status", "Registered (IST)",
                "Confirmed (IST)", "Lead participant", "Church", "Place", "Participants", "Adults", "Children",
                "Accommodation nights", "Registration (₹)", "Accommodation net (₹)", "Subsidy choice", "Subsidy waived (₹)",
                "Gift offering (₹)", "Payable (₹)", "Paid (₹)", "Open payment review"));
        headers.addAll(includeContact ? List.of("Mobile", "Alternative mobile", "Email") : List.of("Mobile (masked)"));
        Sheet sh = sheet(wb, st, "Bookings", headers, new int[] { 16, 16, 14, 18, 18, 24, 26, 16, 12, 9, 9, 12, 13, 15, 16, 14, 14, 13, 13, 12, 18, 18, 28 });
        int r = 1;
        for (Map.Entry<Long, BookingRow> e : rows) {
            BookingRow b = e.getValue();
            Row row = sh.createRow(r++);
            int c = 0;
            text(st, row, c++, b.reference());
            text(st, row, c++, label(b.bookingStatus()));
            text(st, row, c++, label(b.paymentStatus()));
            date(row, c++, st, b.createdAt());
            date(row, c++, st, b.confirmedAt());
            text(st, row, c++, b.leadName());
            text(st, row, c++, b.leadChurch());
            text(st, row, c++, b.leadPlace());
            number(row, c++, b.participants());
            number(row, c++, b.adults());
            number(row, c++, b.children());
            number(row, c++, b.accommodationNights());
            money(row, c++, st, b.registration());
            money(row, c++, st, b.accommodationNet());
            text(st, row, c++, b.accommodationNights() == 0 ? "" : b.subsidyOptOut() ? "Full amount (no subsidy)" : "Subsidised");
            money(row, c++, st, b.subsidyWaived());
            money(row, c++, st, b.gift());
            money(row, c++, st, b.payable());
            money(row, c++, st, b.paid());
            text(st, row, c++, b.openReview() ? "Yes" : "");
            if (includeContact) {
                String[] ct = contacts.getOrDefault(e.getKey(), new String[3]);
                text(st, row, c++, ct[0]);
                text(st, row, c++, ct[1]);
                text(st, row, c, ct[2]);
            } else {
                text(st, row, c, b.maskedMobile());
            }
        }
        finish(sh, headers.size(), r);
    }

    private void writeParticipants(SXSSFWorkbook wb, Styles st, List<Map.Entry<Long, BookingRow>> rows,
            List<ParticipantLine> lines, List<LocalDate> days, List<LocalDate> nights) {
        Map<Long, BookingRow> byId = new HashMap<>();
        rows.forEach(e -> byId.put(e.getKey(), e.getValue()));
        DateTimeFormatter dm = DateTimeFormatter.ofPattern("d MMM");
        List<String> headers = new ArrayList<>(List.of("Booking reference", "Booking status", "Name", "Age", "Age class",
                "Gender", "Church", "Place", "Participant status"));
        days.forEach(d -> headers.add("Attends " + d.format(dm)));
        headers.addAll(List.of("Accommodation", "Dormitory"));
        nights.forEach(n -> headers.add("Night of " + n.format(dm)));
        headers.add("Accommodation preference");
        int[] widths = new int[headers.size()];
        java.util.Arrays.fill(widths, 14);
        widths[2] = 26;
        widths[6] = 26;
        widths[headers.size() - 1] = 32;
        Sheet sh = sheet(wb, st, "Participants", headers, widths);
        int r = 1;
        for (ParticipantLine p : lines) {
            BookingRow b = byId.get(p.bookingId());
            Row row = sh.createRow(r++);
            int c = 0;
            text(st, row, c++, b.reference());
            text(st, row, c++, label(b.bookingStatus()));
            text(st, row, c++, p.name());
            number(row, c++, p.age());
            text(st, row, c++, label(p.category()));
            text(st, row, c++, label(p.gender()));
            text(st, row, c++, p.church());
            text(st, row, c++, p.place());
            text(st, row, c++, label(p.status()));
            for (LocalDate d : days) {
                text(st, row, c++, p.attending().contains(d) ? "Yes" : "");
            }
            text(st, row, c++, p.accommodationType() == null ? "None" : "BED".equals(p.accommodationType()) ? "Bed" : "Floor mat");
            text(st, row, c++, p.dorm() == null ? "" : "MALE".equals(p.dorm()) ? "Men's" : "Women's");
            for (LocalDate n : nights) {
                text(st, row, c++, p.nights().getOrDefault(n, ""));
            }
            text(st, row, c, p.preference());
        }
        finish(sh, headers.size(), r);
    }

    private void writeInfo(SXSSFWorkbook wb, Styles st, OffsetDateTime now, BookingSearch search, boolean includeContact,
            int bookingCount, int participantCount) {
        Sheet sh = wb.createSheet("Export info");
        sh.setColumnWidth(0, 24 * 256);
        sh.setColumnWidth(1, 60 * 256);
        List<String[]> lines = new ArrayList<>();
        lines.add(new String[] { "Report", "Family Camp 2027 bookings" });
        lines.add(new String[] { "Generated (IST)", now.toLocalDateTime().withNano(0).toString().replace('T', ' ') });
        lines.add(new String[] { "Generated by", CurrentAdmin.require().displayName() });
        lines.add(new String[] { "Bookings", String.valueOf(bookingCount) });
        lines.add(new String[] { "Participants", String.valueOf(participantCount) });
        lines.add(new String[] { "Contact details", includeContact ? "Included (full mobile and email)" : "Masked" });
        search.describe().forEach((k, v) -> lines.add(new String[] { "Filter: " + k, String.valueOf(v) }));
        lines.add(new String[] { "Note", "Unpaid checkouts are not registrations (A8). Amounts are rupees. "
                + "Contains personal data: store securely and do not forward." });
        int r = 0;
        for (String[] l : lines) {
            Row row = sh.createRow(r++);
            Cell k = row.createCell(0);
            k.setCellValue(l[0]);
            k.setCellStyle(st.bold);
            text(st, row, 1, l[1]);
        }
    }

    private Sheet sheet(SXSSFWorkbook wb, Styles st, String name, List<String> headers, int[] widths) {
        Sheet sh = wb.createSheet(name);
        Row h = sh.createRow(0);
        for (int i = 0; i < headers.size(); i++) {
            Cell cell = h.createCell(i);
            cell.setCellValue(headers.get(i));
            cell.setCellStyle(st.header);
            sh.setColumnWidth(i, Math.min(255, i < widths.length ? widths[i] : 14) * 256);
        }
        sh.createFreezePane(1, 1);
        return sh;
    }

    private static void finish(Sheet sh, int columns, int rows) {
        if (rows > 1) {
            sh.setAutoFilter(new CellRangeAddress(0, rows - 1, 0, columns - 1));
        }
    }

    // ------------------------------------------------------------------ cells

    private static final class Styles {
        final CellStyle header;
        final CellStyle bold;
        final CellStyle money;
        final CellStyle date;
        final CellStyle quoted;

        Styles(SXSSFWorkbook wb) {
            quoted = wb.createCellStyle();
            quoted.setQuotePrefixed(true);
            Font boldFont = wb.createFont();
            boldFont.setBold(true);
            header = wb.createCellStyle();
            header.setFont(boldFont);
            header.setWrapText(true);
            bold = wb.createCellStyle();
            bold.setFont(boldFont);
            money = wb.createCellStyle();
            money.setDataFormat(wb.createDataFormat().getFormat("#,##0.00"));
            date = wb.createCellStyle();
            date.setDataFormat(wb.createDataFormat().getFormat("dd-mmm-yyyy hh:mm"));
        }
    }

    private static final java.util.regex.Pattern PHONE = java.util.regex.Pattern.compile("^\\+[0-9 •]+$");

    public static boolean risky(String value) {
        if (value == null || value.isEmpty()) {
            return false;
        }
        char first = value.charAt(0);
        return first == '=' || first == '+' || first == '-' || first == '@' || first == '\t' || first == '\r';
    }

    /**
     * docs/12 §6: a value starting with = + - @ (or tab/CR) is prefixed with an apostrophe so a spreadsheet never
     * runs it. Phone numbers ("+91…") keep their text; {@link #text} marks those cells quote-prefixed instead.
     */
    public static String safe(String value) {
        return risky(value) && !PHONE.matcher(value).matches() ? "'" + value : value;
    }

    private static void text(Styles st, Row row, int col, String value) {
        if (value != null && !value.isEmpty()) {
            Cell cell = row.createCell(col);
            cell.setCellValue(safe(value));
            if (risky(value) && PHONE.matcher(value).matches()) {
                cell.setCellStyle(st.quoted);
            }
        }
    }

    private static void number(Row row, int col, long value) {
        row.createCell(col).setCellValue(value);
    }

    private static void money(Row row, int col, Styles st, long paise) {
        Cell c = row.createCell(col);
        c.setCellValue(paise / 100.0);
        c.setCellStyle(st.money);
    }

    private static void date(Row row, int col, Styles st, OffsetDateTime t) {
        if (t != null) {
            Cell c = row.createCell(col);
            c.setCellValue(LocalDateTime.from(t.toLocalDateTime()));
            c.setCellStyle(st.date);
        }
    }

    /** "PAYMENT_REVIEW" → "Payment review". */
    static String label(String code) {
        if (code == null) {
            return null;
        }
        String s = code.replace('_', ' ').toLowerCase(java.util.Locale.ROOT);
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }
}
