package com.family.camp.notification;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.web.util.HtmlUtils;

import com.family.camp.config.AppProperties;

/**
 * Builds the English emails (decision 5) from the current database state at send time, so an email always shows
 * the latest booking and room details. Only the booking's own details are included; never admin notes.
 */
@Component
public class EmailRenderer {

    public record Message(String subject, String text, String html) {
    }

    private static final DateTimeFormatter SHORT_DAY = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a", Locale.ENGLISH);

    private final JdbcTemplate jdbc;
    private final ZoneId zone;

    public EmailRenderer(JdbcTemplate jdbc, AppProperties props) {
        this.jdbc = jdbc;
        this.zone = props.businessZone();
    }

    /** Empty when the template has no content yet (the worker marks the row dead with a clear reason). */
    public Optional<Message> render(EmailOutbox.Template template, long bookingId, String dedupeKey) {
        Context c = context(bookingId);
        return switch (template) {
            case BOOKING_CONFIRMATION -> Optional.of(confirmation(c));
            case PAYMENT_RECEIPT -> receipt(c, trailingId(dedupeKey));
            case ROOM_ALLOCATION -> Optional.of(rooms(c));
            case BOOKING_MODIFIED -> changed(c, trailingId(dedupeKey));
            case BOOKING_CANCELLED -> cancelled(c, trailingId(dedupeKey));
            default -> Optional.empty();
        };
    }

    /** 2 Corinthians 9:7 (NIV), shown on the standalone gift offering receipt (page and email). */
    public static final String GIFT_VERSE = "\"Each of you should give what you have decided in your heart to give, not reluctantly or "
            + "under compulsion, for God loves a cheerful giver.\" \u2014 2 Corinthians 9:7 (NIV)";

    /**
     * V14 standalone gift offering receipt (English only). Rendered from the persisted offering at send time; empty
     * (the worker marks the row dead) if the offering is not a verified payment.
     */
    public Optional<Message> renderGiftOffering(long giftOfferingId) {
        List<Map<String, Object>> rows = jdbc.queryForList("""
                SELECT receipt_number, contributor_name, amount_paise, provider_payment_id, paid_at, status
                  FROM gift_offering WHERE id = ?""", giftOfferingId);
        if (rows.isEmpty() || !"PAID".equals(rows.get(0).get("status"))) {
            return Optional.empty();
        }
        Map<String, Object> g = rows.get(0);
        Map<String, Object> s = jdbc.queryForMap(
                "SELECT event_name, public_help_phone, public_help_email FROM camp_settings ORDER BY id LIMIT 1");
        String event = (String) s.get("event_name");
        String name = (String) g.get("contributor_name");
        String receipt = (String) g.get("receipt_number");
        Body b = new Body(event, (String) s.get("public_help_phone"), (String) s.get("public_help_email"),
                name == null || name.isBlank() ? "Dear friend," : "Dear " + name + ",",
                "You received this email because this address was given with gift offering " + receipt + ".",
                List.of("Family Camp Organising Team", "Madurai Gospel Hall"));
        b.para("Thank you for your generous gift offering towards " + event + ".");
        b.para("We have successfully received your contribution.");
        b.heading("Gift Offering Receipt");
        Map<String, String> facts = new LinkedHashMap<>();
        facts.put("Receipt Number", receipt);
        facts.put("Payment Date", stamp(g.get("paid_at")));
        facts.put("Payment Reference", (String) g.get("provider_payment_id"));
        facts.put("Payment Status", "Successful");
        b.facts(facts, "Offering Amount", rupees(num(g.get("amount_paise"))));
        b.quote(GIFT_VERSE);
        b.para("Your generosity will help support the expenses of " + event + ".");
        b.para("We sincerely appreciate your support.");
        b.para("Thank you and God bless you!");
        return Optional.of(b.build("Thank You for Your Gift Offering \u2013 " + event));
    }

    // ------------------------------------------------------------------ templates

    private Message confirmation(Context c) {
        String subject = "Booking confirmed: " + c.reference + " | " + c.event;
        Body b = new Body(c);
        b.para("Thank you for registering for " + c.event + ". Your booking is confirmed.");
        b.facts(Map.of("Booking reference", c.reference), "Total paid", rupees(c.payable));
        b.heading("Participants");
        List<String[]> rows = new ArrayList<>();
        for (Person p : c.people) {
            rows.add(new String[] { p.name, days(p.days), p.accommodation == null ? "None" : p.accommodation
                    + " (" + nights(p.nights.keySet()) + ")" });
        }
        b.table(new String[] { "Name", "Attending", "Accommodation" }, rows);
        if (c.people.stream().anyMatch(p -> p.accommodation != null)) {
            b.para("Rooms are assigned by the organisers before the camp. We will email you when rooms are assigned.");
        }
        charges(b, c);
        thanks(b, c);
        b.para("You can check your booking at any time on the camp website using your registered mobile number.");
        return b.build(subject);
    }

    private Optional<Message> receipt(Context c, Long txnId) {
        if (txnId == null) {
            return Optional.empty();
        }
        List<Map<String, Object>> txn = jdbc.queryForList("""
                SELECT provider_payment_id, amount_paise, method, captured_at, created_at
                  FROM payment_transaction WHERE id = ? AND booking_id = ?""", txnId, c.bookingId);
        if (txn.isEmpty()) {
            return Optional.empty();
        }
        Map<String, Object> t = txn.get(0);
        Object at = t.get("captured_at") != null ? t.get("captured_at") : t.get("created_at");
        String subject = "Payment receipt: " + c.reference + " | " + c.event;
        Body b = new Body(c);
        b.para("We have received your payment for " + c.event + ".");
        Map<String, String> facts = new LinkedHashMap<>();
        facts.put("Booking reference", c.reference);
        facts.put("Paid on", stamp(at));
        if (t.get("method") != null) {
            facts.put("Payment method", label(t.get("method").toString()));
        }
        facts.put("Razorpay payment ID", t.get("provider_payment_id").toString());
        b.facts(facts, "Amount paid", rupees(((Number) t.get("amount_paise")).longValue()));
        charges(b, c);
        thanks(b, c);
        b.para("Please keep this email as your receipt.");
        return Optional.of(b.build(subject));
    }

    private Message rooms(Context c) {
        String subject = "Room details updated: " + c.reference + " | " + c.event;
        Body b = new Body(c);
        b.para("The room details for your booking have been updated. Here is the latest information.");
        b.facts(Map.of("Booking reference", c.reference), null, null);
        List<String[]> rows = new ArrayList<>();
        for (Person p : c.people) {
            for (Map.Entry<LocalDate, String> n : p.nights.entrySet()) {
                rows.add(new String[] { p.name, "Night of " + n.getKey().format(SHORT_DAY),
                        n.getValue() == null ? "Not assigned yet" : n.getValue() });
            }
        }
        if (rows.isEmpty()) {
            b.para("No one in this booking has accommodation now.");
        } else {
            b.table(new String[] { "Name", "Night", "Room" }, rows);
        }
        b.para("Room details can change before the camp. You can always check the latest details on the camp "
                + "website using your registered mobile number.");
        return b.build(subject);
    }

    /** D9: the booking was changed by the organisers. Shows the current booking and the recorded difference. */
    private Optional<Message> changed(Context c, Long modificationId) {
        Optional<long[]> diff = difference(c, modificationId);
        if (diff.isEmpty()) {
            return Optional.empty();
        }
        String subject = "Booking updated: " + c.reference + " | " + c.event;
        Body b = new Body(c);
        b.para("The organisers have updated your booking for " + c.event + ". Here are the current details.");
        b.facts(amounts(c, diff.get()), "New total", rupees(c.payable));
        if (c.people.isEmpty()) {
            b.para("No one is registered on this booking now.");
        } else {
            b.heading("Participants");
            b.table(new String[] { "Name", "Attending", "Accommodation" }, peopleRows(c));
        }
        differenceNote(b, diff.get()[1] - diff.get()[0]);
        b.para("You can check your booking at any time on the camp website using your registered mobile number.");
        return Optional.of(b.build(subject));
    }

    /** D9: the whole booking was cancelled by the organisers. */
    private Optional<Message> cancelled(Context c, Long modificationId) {
        Optional<long[]> diff = difference(c, modificationId);
        if (diff.isEmpty()) {
            return Optional.empty();
        }
        String subject = "Booking cancelled: " + c.reference + " | " + c.event;
        Body b = new Body(c);
        b.para("Your booking for " + c.event + " has been cancelled by the organisers.");
        b.facts(Map.of("Booking reference", c.reference), null, null);
        differenceNote(b, diff.get()[1] - diff.get()[0]);
        return Optional.of(b.build(subject));
    }

    /** [previous, revised] payable for the change, or empty if the change is not this booking's. */
    private Optional<long[]> difference(Context c, Long modificationId) {
        if (modificationId == null) {
            return Optional.empty();
        }
        return jdbc.query("SELECT previous_payable_paise, revised_payable_paise FROM booking_modification "
                + "WHERE id = ? AND booking_id = ?", (rs, i) -> new long[] { rs.getLong(1), rs.getLong(2) },
                modificationId, c.bookingId).stream().findFirst();
    }

    private static Map<String, String> amounts(Context c, long[] diff) {
        Map<String, String> facts = new LinkedHashMap<>();
        facts.put("Booking reference", c.reference);
        if (diff[0] != diff[1]) {
            facts.put("Previous total", rupees(diff[0]));
        }
        return facts;
    }

    /** No promises: the difference is settled manually by the organisers (D9). */
    private static void differenceNote(Body b, long difference) {
        if (difference > 0) {
            b.para("The new total is " + rupees(difference) + " more than before. The organisers will contact you "
                    + "about paying the difference.");
        } else if (difference < 0) {
            b.para("The new total is " + rupees(-difference) + " less than before. The organisers will contact you "
                    + "about the difference.");
        }
    }

    private static List<String[]> peopleRows(Context c) {
        List<String[]> rows = new ArrayList<>();
        for (Person p : c.people) {
            rows.add(new String[] { p.name, days(p.days), p.accommodation == null ? "None" : p.accommodation
                    + " (" + nights(p.nights.keySet()) + ")" });
        }
        return rows;
    }

    // ------------------------------------------------------------------ data

    private record Person(String name, List<LocalDate> days, String accommodation, Map<LocalDate, String> nights) {
    }

    /** Price breakdown of the current revision, from persisted booking data (never recomputed). */
    private static void charges(Body b, Context c) {
        b.heading("Charges");
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[] { "Registration fees", rupees(c.registration) });
        if (c.gross > 0) {
            rows.add(new String[] { "Accommodation", rupees(c.gross) });
            if (c.subsidy > 0) {
                rows.add(new String[] { "MGH subsidy", "- " + rupees(c.subsidy) });
            }
            if (c.waived > 0) {
                rows.add(new String[] { "MGH subsidy waived (full amount paid)", rupees(c.waived) });
            }
            rows.add(new String[] { "Accommodation payable", rupees(c.gross - c.subsidy) });
        }
        if (c.gift > 0) {
            rows.add(new String[] { "Gift offering", rupees(c.gift) });
        }
        rows.add(new String[] { "Total", rupees(c.payable) });
        b.table(new String[] { "Item", "Amount" }, rows);
    }

    /** V13 thank-you notes, only when they apply. */
    private static void thanks(Body b, Context c) {
        if (c.optOut && c.gross > 0) {
            b.para("Thank you for choosing to support the Family Camp by paying the full accommodation amount without "
                    + "availing the MGH subsidy. Your generosity helps us meet the camp expenses.");
        }
        if (c.gift > 0) {
            b.para("Thank you for your generous gift offering of " + rupees(c.gift)
                    + " towards Family Camp 2027. Your contribution is greatly appreciated.");
        }
    }

    private record Context(long bookingId, String reference, String event, String helpPhone, String helpEmail,
            long registration, long gross, long subsidy, long payable, List<Person> people, boolean optOut, long waived,
            long gift) {
    }

    private Context context(long bookingId) {
        Map<String, Object> b = jdbc.queryForMap("""
                SELECT public_reference, registration_total_paise, accommodation_gross_paise,
                       accommodation_subsidy_paise, payable_total_paise, subsidy_opt_out,
                       accommodation_subsidy_waived_paise, gift_paise FROM booking WHERE id = ?""", bookingId);
        Map<String, Object> s = jdbc.queryForMap(
                "SELECT event_name, public_help_phone, public_help_email FROM camp_settings ORDER BY id LIMIT 1");
        Map<Long, Person> people = new LinkedHashMap<>();
        jdbc.query("""
                SELECT id, full_name, accommodation_type, mat_dormitory FROM participant
                 WHERE booking_id = ? AND participant_status = 'ACTIVE' ORDER BY sort_order""", rs -> {
            people.put(rs.getLong("id"), new Person(rs.getString("full_name"), new ArrayList<>(),
                    accommodation(rs.getString("accommodation_type"), rs.getString("mat_dormitory")), new TreeMap<>()));
        }, bookingId);
        jdbc.query("""
                SELECT a.participant_id, a.camp_date FROM participant_attendance a
                  JOIN participant p ON p.id = a.participant_id
                 WHERE p.booking_id = ? ORDER BY a.camp_date""", rs -> {
            Person p = people.get(rs.getLong(1));
            if (p != null) {
                p.days.add(rs.getObject(2, LocalDate.class));
            }
        }, bookingId);
        jdbc.query("""
                SELECT n.participant_id, n.night_date,
                       CONCAT(bd.name, ', ', f.name, ', room ', r.room_code) AS room
                  FROM participant_accommodation_night n
                  JOIN participant p ON p.id = n.participant_id
                  LEFT JOIN room_allocation a ON a.active_accommodation_night_id = n.id
                  LEFT JOIN room r ON r.id = a.room_id
                  LEFT JOIN floor f ON f.id = r.floor_id
                  LEFT JOIN building bd ON bd.id = f.building_id
                 WHERE p.booking_id = ? AND n.status IN ('CONFIRMED','PAYMENT_REVIEW')""", rs -> {
            Person p = people.get(rs.getLong(1));
            if (p != null) {
                p.nights.put(rs.getObject(2, LocalDate.class), rs.getString(3));
            }
        }, bookingId);
        List<Person> list = people.values().stream()
                .map(p -> p.nights.isEmpty() ? new Person(p.name, p.days, null, p.nights) : p).toList();
        return new Context(bookingId, (String) b.get("public_reference"), (String) s.get("event_name"),
                (String) s.get("public_help_phone"), (String) s.get("public_help_email"),
                num(b.get("registration_total_paise")), num(b.get("accommodation_gross_paise")),
                num(b.get("accommodation_subsidy_paise")), num(b.get("payable_total_paise")), list,
                Boolean.TRUE.equals(b.get("subsidy_opt_out")) || Long.valueOf(1).equals(asLong(b.get("subsidy_opt_out"))),
                num(b.get("accommodation_subsidy_waived_paise")), num(b.get("gift_paise")));
    }

    // ------------------------------------------------------------------ helpers

    private static String accommodation(String type, String dorm) {
        if (type == null) {
            return null;
        }
        if ("BED".equals(type)) {
            return "Bed, family room";
        }
        return "FEMALE".equals(dorm) ? "Floor mat, women's dormitory" : "Floor mat, men's dormitory";
    }

    private static String days(List<LocalDate> days) {
        return days.isEmpty() ? "-" : String.join(", ", days.stream().map(d -> d.format(SHORT_DAY)).toList());
    }

    private static String nights(java.util.Set<LocalDate> nights) {
        return (nights.size() == 1 ? "night of " : "nights of ")
                + String.join(" and ", nights.stream().map(d -> d.format(SHORT_DAY)).toList());
    }

    private String stamp(Object value) {
        Instant at = value instanceof java.time.LocalDateTime l ? l.atZone(ZoneId.of("UTC")).toInstant()
                : value instanceof java.sql.Timestamp ts ? ts.toInstant() : null;
        return at == null ? "-" : at.atZone(zone).format(STAMP) + " IST";
    }

    static Long trailingId(String dedupeKey) {
        if (dedupeKey == null) {
            return null;
        }
        try {
            return Long.parseLong(dedupeKey.substring(dedupeKey.lastIndexOf(':') + 1));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static Long asLong(Object o) {
        return o instanceof Number n ? n.longValue() : null;
    }

    private static long num(Object o) {
        return o == null ? 0 : ((Number) o).longValue();
    }

    private static String label(String code) {
        String s = code.replace('_', ' ').toLowerCase(Locale.ROOT);
        return s.equals("upi") ? "UPI" : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /** Indian digit grouping: 123456789 paise → "₹12,34,567.89". */
    public static String rupees(long paise) {
        boolean neg = paise < 0;
        long abs = Math.abs(paise);
        String whole = Long.toString(abs / 100);
        StringBuilder out = new StringBuilder();
        int n = whole.length();
        if (n <= 3) {
            out.append(whole);
        } else {
            String head = whole.substring(0, n - 3);
            for (int i = 0; i < head.length(); i++) {
                if (i > 0 && (head.length() - i) % 2 == 0) {
                    out.append(',');
                }
                out.append(head.charAt(i));
            }
            out.append(',').append(whole.substring(n - 3));
        }
        return (neg ? "-" : "") + "\u20B9" + out + String.format(".%02d", abs % 100);
    }

    /** Plain-text and HTML bodies built side by side; every dynamic value is HTML-escaped. */
    private static final class Body {
        private final String event;
        private final String helpPhone;
        private final String helpEmail;
        private final String footer;
        private final List<String> signature;
        private final StringBuilder text = new StringBuilder();
        private final StringBuilder html = new StringBuilder();

        Body(Context c) {
            this(c.event, c.helpPhone, c.helpEmail, "Dear participant,",
                    "You received this email because this address was given when booking " + c.reference + ".",
                    List.of("Madurai Gospel Hall"));
        }

        Body(String event, String helpPhone, String helpEmail, String greeting, String footer, List<String> signature) {
            this.event = event;
            this.helpPhone = helpPhone;
            this.helpEmail = helpEmail;
            this.footer = footer;
            this.signature = signature;
            text.append(greeting).append("\n\n");
            html.append("<p>").append(esc(greeting)).append("</p>");
        }

        void para(String s) {
            text.append(s).append("\n\n");
            html.append("<p>").append(esc(s)).append("</p>");
        }

        void quote(String s) {
            text.append(s).append("\n\n");
            html.append("<p style=\"margin:16px 0;padding:8px 16px;border-left:3px solid #E8A317;font-style:italic;color:#33443b\">")
                    .append(esc(s)).append("</p>");
        }

        void heading(String s) {
            text.append(s).append("\n");
            html.append("<h3 style=\"margin:24px 0 8px;font-size:16px;color:#1F5C45\">").append(esc(s)).append("</h3>");
        }

        void facts(Map<String, String> facts, String highlightLabel, String highlightValue) {
            html.append("<table role=\"presentation\" style=\"border-collapse:collapse;margin:8px 0 16px\">");
            facts.forEach((k, v) -> row(k, v, false));
            if (highlightLabel != null) {
                row(highlightLabel, highlightValue, true);
            }
            html.append("</table>");
            text.append("\n");
        }

        private void row(String k, String v, boolean strong) {
            text.append(k).append(": ").append(v).append("\n");
            html.append("<tr><td style=\"padding:4px 16px 4px 0;color:#4a5a52\">").append(esc(k))
                    .append("</td><td style=\"padding:4px 0;").append(strong ? "font-weight:700;font-size:18px" : "font-weight:600")
                    .append("\">").append(esc(v)).append("</td></tr>");
        }

        void table(String[] head, List<String[]> rows) {
            html.append("<table style=\"border-collapse:collapse;width:100%;margin:0 0 16px;font-size:14px\"><tr>");
            for (String h : head) {
                html.append("<th align=\"left\" style=\"padding:8px;border-bottom:2px solid #1F5C45\">").append(esc(h)).append("</th>");
            }
            html.append("</tr>");
            for (String[] r : rows) {
                text.append("- ").append(String.join(" | ", r)).append("\n");
                html.append("<tr>");
                for (String cell : r) {
                    html.append("<td style=\"padding:8px;border-bottom:1px solid #dfe7e2;vertical-align:top\">")
                            .append(esc(cell)).append("</td>");
                }
                html.append("</tr>");
            }
            html.append("</table>");
            text.append("\n");
        }

        Message build(String subject) {
            List<String> help = new ArrayList<>();
            if (helpPhone != null && !helpPhone.isBlank()) {
                help.add("phone " + helpPhone);
            }
            if (helpEmail != null && !helpEmail.isBlank()) {
                help.add("email " + helpEmail);
            }
            if (!help.isEmpty()) {
                para("Questions? Contact the organisers by " + String.join(" or ", help) + ".");
            }
            signature.forEach(line -> text.append(line).append("\n"));
            text.append(event).append("\n");
            text.append("\n").append(footer).append("\n");
            String page = "<!DOCTYPE html><html><body style=\"margin:0;background:#f3f7f4\">"
                    + "<div style=\"max-width:600px;margin:0 auto;padding:24px;font-family:Arial,Helvetica,sans-serif;"
                    + "color:#1c2a23;line-height:1.5;background:#ffffff\">"
                    + "<div style=\"font-size:20px;font-weight:700;color:#1F5C45;margin-bottom:16px\">" + esc(event) + "</div>"
                    + html
                    + "<p style=\"margin-top:24px\">" + String.join("<br>", signature.stream().map(Body::esc).toList()) + "</p>"
                    + "<p style=\"font-size:12px;color:#6b7a72;border-top:1px solid #dfe7e2;padding-top:12px\">"
                    + esc(footer) + "</p></div></body></html>";
            return new Message(subject, text.toString(), page);
        }

        private static String esc(String s) {
            return s == null ? "" : HtmlUtils.htmlEscape(s);
        }
    }

}
