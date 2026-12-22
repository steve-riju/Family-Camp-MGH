package com.family.camp.booking;

import java.sql.Date;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import com.family.camp.audit.SecurityEvent;
import com.family.camp.audit.SecurityEventService;
import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;
import com.family.camp.common.ratelimit.RateLimiter;
import com.family.camp.common.validation.IndianMobile;
import com.family.camp.config.AppProperties;
import com.family.camp.security.HashingService;

/**
 * FR-PUB-14 / docs/10 §3.6 / A11: lookup by primary mobile, no OTP (a documented, accepted privacy risk).
 * Returns only participant name, church, place, booking/payment status and accommodation nights with their
 * room once allocated. Unpaid bookings are never shown (A8). No match → an empty list (generic response).
 * Each lookup is a security event keyed by an HMAC of the number (never the number itself).
 */
@Service
public class PublicLookupService {

    public record LookupView(List<BookingSummary> bookings) {
    }

    public record BookingSummary(String bookingReference, Booking.Status bookingStatus, Booking.PaymentStatus paymentStatus,
            List<ParticipantSummary> participants) {
    }

    public record ParticipantSummary(String name, String church, String place, List<NightSummary> accommodation) {
    }

    /** allocationStatus: ALLOCATED, AWAITING_ALLOCATION or UNDER_REVIEW (paid, place not yet secured — D10). */
    public record NightSummary(LocalDate nightDate, String type, String building, String floor, String room,
            String allocationStatus) {
    }

    private static final String VISIBLE = "('CONFIRMED','PAYMENT_REVIEW','CANCELLED')";

    private final JdbcTemplate jdbc;
    private final RateLimiter rateLimiter;
    private final SecurityEventService securityEvents;
    private final HashingService hashing;
    private final AppProperties.RateLimit limits;

    public PublicLookupService(JdbcTemplate jdbc, RateLimiter rateLimiter, SecurityEventService securityEvents,
            HashingService hashing, AppProperties props) {
        this.jdbc = jdbc;
        this.rateLimiter = rateLimiter;
        this.securityEvents = securityEvents;
        this.hashing = hashing;
        this.limits = props.rateLimit();
    }

    public LookupView lookup(String rawMobile, String clientIp) {
        String ipKey = clientIp == null ? "unknown" : hashing.hash(clientIp);
        if (!rateLimiter.tryAcquire("lookup-ip", ipKey, limits.lookupPerMinute(), Duration.ofMinutes(1))) {
            rateLimited(clientIp);
        }
        String mobile = IndianMobile.normalize(rawMobile).orElseThrow(() -> new BusinessException(ErrorCode.VALIDATION_ERROR,
                ErrorCode.VALIDATION_ERROR.defaultMessage(), Map.of("mobile", "Enter a valid Indian mobile number.")));
        if (!rateLimiter.tryAcquire("lookup-number", hashing.hash(mobile), limits.lookupPerNumberPerHour(), Duration.ofHours(1))) {
            rateLimited(mobile);
        }
        Map<Long, BookingSummary> bookings = new LinkedHashMap<>();
        Map<Long, List<NightSummary>> nightsByParticipant = new LinkedHashMap<>();
        jdbc.query("""
                SELECT n.participant_id, n.night_date, n.accommodation_type, n.status, bl.name AS building, f.name AS floor, r.room_code
                  FROM participant_accommodation_night n
                  JOIN participant p ON p.id = n.participant_id
                  JOIN booking b ON b.id = p.booking_id
                  LEFT JOIN room_allocation a ON a.accommodation_night_id = n.id AND a.status = 'ACTIVE'
                  LEFT JOIN room r ON r.id = a.room_id
                  LEFT JOIN floor f ON f.id = r.floor_id
                  LEFT JOIN building bl ON bl.id = f.building_id
                 WHERE b.primary_mobile = ? AND b.booking_status IN """ + VISIBLE + " AND n.status <> 'CANCELLED' ORDER BY n.night_date",
                rs -> {
                    String room = rs.getString("room_code");
                    String status = room != null ? "ALLOCATED"
                            : "PAYMENT_REVIEW".equals(rs.getString("status")) ? "UNDER_REVIEW" : "AWAITING_ALLOCATION";
                    nightsByParticipant.computeIfAbsent(rs.getLong("participant_id"), k -> new ArrayList<>())
                            .add(new NightSummary(rs.getObject("night_date", Date.class).toLocalDate(),
                                    rs.getString("accommodation_type"), rs.getString("building"), rs.getString("floor"), room, status));
                }, mobile);
        jdbc.query("""
                SELECT b.id, b.public_reference, b.booking_status, b.payment_status, p.id AS participant_id,
                       p.full_name, p.church_name, p.place
                  FROM booking b JOIN participant p ON p.booking_id = b.id
                 WHERE b.primary_mobile = ? AND b.booking_status IN """ + VISIBLE + """
                    AND (p.participant_status = 'ACTIVE' OR b.booking_status = 'CANCELLED')
                 ORDER BY b.created_at, b.id, p.sort_order""",
                rs -> {
                    String reference = rs.getString("public_reference");
                    Booking.Status status = sqlEnum(Booking.Status.class, rs.getString("booking_status"));
                    Booking.PaymentStatus payment = sqlEnum(Booking.PaymentStatus.class, rs.getString("payment_status"));
                    BookingSummary booking = bookings.computeIfAbsent(rs.getLong("id"),
                            id -> new BookingSummary(reference, status, payment, new ArrayList<>()));
                    booking.participants().add(new ParticipantSummary(rs.getString("full_name"), rs.getString("church_name"),
                            rs.getString("place"), nightsByParticipant.getOrDefault(rs.getLong("participant_id"), List.of())));
                }, mobile);
        securityEvents.record(bookings.isEmpty() ? SecurityEvent.Type.LOOKUP_NO_MATCH : SecurityEvent.Type.LOOKUP_MATCH,
                mobile, null);
        return new LookupView(List.copyOf(bookings.values()));
    }

    private void rateLimited(String subject) {
        securityEvents.record(SecurityEvent.Type.LOOKUP_RATE_LIMITED, subject, null);
        throw new BusinessException(ErrorCode.RATE_LIMITED);
    }

    private static <E extends Enum<E>> E sqlEnum(Class<E> type, String value) {
        return Enum.valueOf(type, value);
    }
}
