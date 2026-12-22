package com.family.camp.booking;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.hibernate.exception.ConstraintViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.family.camp.audit.AuditAction;
import com.family.camp.audit.AuditService;
import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;
import com.family.camp.notification.AdminNotification;
import com.family.camp.notification.NotificationService;
import com.family.camp.security.CurrentAdmin;

import jakarta.persistence.EntityManager;

/**
 * D6 duplicate participant warnings: warn admins, never block and never merge.
 * <p>A possible duplicate is two active participants in <em>different</em> registered bookings (CONFIRMED or
 * PAYMENT_REVIEW; unpaid checkouts never count, A8) with the same name, ignoring case, spaces and punctuation, and
 * ages at most one year apart. An admin may mark a pair as "not a duplicate" (reason, audited); it then stops
 * warning. Matching runs in memory over registered participants, which number in the low thousands.
 */
@Service
public class DuplicateService {

    static final int AGE_TOLERANCE = 1;

    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final NotificationService notifications;
    private final EntityManager em;

    public DuplicateService(JdbcTemplate jdbc, AuditService audit, NotificationService notifications, EntityManager em) {
        this.em = em;
        this.jdbc = jdbc;
        this.audit = audit;
        this.notifications = notifications;
    }

    public record Person(long participantId, long bookingId, String reference, String bookingStatus, String name, int age,
            String church, String place, LocalDateTime registeredAt) {
    }

    /** A suspected pair, seen from {@code participant}'s booking. */
    public record Warning(long participantId, String participantName, long otherParticipantId, String otherName,
            int otherAge, String otherChurch, String otherPlace, String otherReference, String otherBookingStatus) {
    }

    private record Pair(Person a, Person b) {
    }

    /** Lower-case letters (any script, with their vowel signs) and digits only: "Ravi  Kumar." → "ravikumar". */
    static String normalize(String name) {
        return name == null ? "" : Normalizer.normalize(name, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{M}\\p{N}]", "");
    }

    // ---------------------------------------------------------------- reads

    @Transactional(readOnly = true)
    public List<Warning> warningsFor(long bookingId) {
        List<Warning> out = new ArrayList<>();
        for (Pair p : pairs()) {
            if (p.a().bookingId() == bookingId) {
                out.add(warning(p.a(), p.b()));
            } else if (p.b().bookingId() == bookingId) {
                out.add(warning(p.b(), p.a()));
            }
        }
        out.sort(Comparator.comparing(Warning::participantId).thenComparing(Warning::otherReference));
        return out;
    }

    /** Every participant currently in a suspected pair. */
    @Transactional(readOnly = true)
    public Set<Long> suspectedIds() {
        Set<Long> ids = new HashSet<>();
        for (Pair p : pairs()) {
            ids.add(p.a().participantId());
            ids.add(p.b().participantId());
        }
        return ids;
    }

    /** Groups of people who may be the same person (pairs joined transitively), largest first. */
    @Transactional(readOnly = true)
    public List<List<Person>> groups() {
        Map<Long, Long> parent = new HashMap<>();
        Map<Long, Person> people = new HashMap<>();
        for (Pair p : pairs()) {
            people.put(p.a().participantId(), p.a());
            people.put(p.b().participantId(), p.b());
            union(parent, p.a().participantId(), p.b().participantId());
        }
        Map<Long, List<Person>> byRoot = new LinkedHashMap<>();
        people.values().stream().sorted(Comparator.comparing(Person::participantId))
                .forEach(x -> byRoot.computeIfAbsent(find(parent, x.participantId()), k -> new ArrayList<>()).add(x));
        return byRoot.values().stream()
                .peek(g -> g.sort(Comparator.comparing(Person::registeredAt).thenComparing(Person::participantId)))
                .sorted(Comparator.<List<Person>>comparingInt(List::size).reversed()
                        .thenComparing(g -> normalize(g.get(0).name())))
                .toList();
    }

    private List<Pair> pairs() {
        List<Person> people = jdbc.query("""
                SELECT p.id, b.id, b.public_reference, b.booking_status, p.full_name, p.entered_age, p.church_name, p.place,
                       b.created_at
                  FROM participant p JOIN booking b ON b.id = p.booking_id
                 WHERE b.booking_status IN ('CONFIRMED','PAYMENT_REVIEW') AND p.participant_status = 'ACTIVE'
                 ORDER BY p.id""",
                (rs, i) -> new Person(rs.getLong(1), rs.getLong(2), rs.getString(3), rs.getString(4), rs.getString(5),
                        rs.getInt(6), rs.getString(7), rs.getString(8), rs.getObject(9, LocalDateTime.class)));
        Set<String> dismissed = new HashSet<>(jdbc.queryForList(
                "SELECT CONCAT(participant_low_id, '-', participant_high_id) FROM duplicate_dismissal", String.class));
        Map<String, List<Person>> byName = people.stream()
                .collect(Collectors.groupingBy(p -> normalize(p.name()), LinkedHashMap::new, Collectors.toList()));
        List<Pair> out = new ArrayList<>();
        byName.forEach((key, group) -> {
            if (key.isEmpty()) {
                return;
            }
            for (int i = 0; i < group.size(); i++) {
                for (int j = i + 1; j < group.size(); j++) {
                    Person a = group.get(i);
                    Person b = group.get(j);
                    if (a.bookingId() != b.bookingId() && Math.abs(a.age() - b.age()) <= AGE_TOLERANCE
                            && !dismissed.contains(a.participantId() + "-" + b.participantId())) {
                        out.add(new Pair(a, b)); // ordered by id, so a < b like the dismissal key
                    }
                }
            }
        });
        return out;
    }

    // ---------------------------------------------------------------- notification

    /**
     * Raises one in-portal warning for a booking that was just confirmed or edited, if any participant may already be
     * registered elsewhere. A new warning appears only when the set of suspected pairs changes.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void notifyIfSuspected(long bookingId, String reference) {
        List<Warning> warnings = warningsFor(bookingId);
        if (warnings.isEmpty()) {
            return;
        }
        Set<String> others = new TreeSet<>();
        Set<String> pairKeys = new TreeSet<>();
        for (Warning w : warnings) {
            others.add(w.otherReference());
            pairKeys.add(Math.min(w.participantId(), w.otherParticipantId()) + "-"
                    + Math.max(w.participantId(), w.otherParticipantId()));
        }
        int people = (int) warnings.stream().map(Warning::participantId).distinct().count();
        notifications.notifyAdmins(AdminNotification.Type.DUPLICATE_PARTICIPANT_SUSPECTED, AdminNotification.Severity.WARNING,
                "Possible duplicate participants",
                "Booking " + reference + " has " + people + (people == 1 ? " participant who" : " participants who")
                        + " may already be registered in booking " + String.join(", ", others)
                        + ". Check both bookings; mark them as not a duplicate if they are different people.",
                bookingId, "booking", bookingId, "DUPLICATE:booking:" + bookingId + ":" + hash(String.join(",", pairKeys)));
    }

    // ---------------------------------------------------------------- dismissal

    /** Marks a suspected pair as different people. Audited on both bookings. */
    @Transactional
    public void dismiss(long participantId, long otherParticipantId, String reason) {
        Long adminId = CurrentAdmin.require().id();
        if (reason == null || reason.isBlank()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, ErrorCode.VALIDATION_ERROR.defaultMessage(),
                    Map.of("reason", "Give a reason"));
        }
        long low = Math.min(participantId, otherParticipantId);
        long high = Math.max(participantId, otherParticipantId);
        Pair pair = pairs().stream().filter(p -> p.a().participantId() == low && p.b().participantId() == high).findFirst()
                .orElseThrow(() -> new BusinessException(ErrorCode.INVALID_STATE_TRANSITION,
                        "These participants are not a suspected duplicate (any more)."));
        String why = reason.trim();
        try {
            em.persist(new DuplicateDismissal(low, high, why, adminId));
            em.flush();
        } catch (ConstraintViolationException e) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "This pair is already marked as not a duplicate.");
        }
        Map<String, Object> after = Map.of("notDuplicate", List.of(pair.a().reference(), pair.b().reference()),
                "participantIds", List.of(low, high));
        audit.recordAdminForBooking(pair.a().bookingId(), AuditAction.DUPLICATE_DISMISSED, "participant", low, why, null, after);
        audit.recordAdminForBooking(pair.b().bookingId(), AuditAction.DUPLICATE_DISMISSED, "participant", high, why, null, after);
    }

    // ---------------------------------------------------------------- helpers

    private static Warning warning(Person mine, Person other) {
        return new Warning(mine.participantId(), mine.name(), other.participantId(), other.name(), other.age(),
                other.church(), other.place(), other.reference(), other.bookingStatus());
    }

    private static long find(Map<Long, Long> parent, long x) {
        long root = x;
        while (parent.getOrDefault(root, root) != root) {
            root = parent.get(root);
        }
        parent.put(x, root);
        return root;
    }

    private static void union(Map<Long, Long> parent, long a, long b) {
        long ra = find(parent, a);
        long rb = find(parent, b);
        if (ra != rb) {
            parent.put(Math.max(ra, rb), Math.min(ra, rb));
        }
    }

    private static String hash(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)))
                    .substring(0, 16);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
