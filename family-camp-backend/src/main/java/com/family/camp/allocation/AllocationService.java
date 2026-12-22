package com.family.camp.allocation;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.family.camp.allocation.AllocationDtos.AllocateRequest;
import com.family.camp.allocation.AllocationDtos.AllocationView;
import com.family.camp.allocation.AllocationDtos.Counts;
import com.family.camp.allocation.AllocationDtos.NightOccupants;
import com.family.camp.allocation.AllocationDtos.Occupant;
import com.family.camp.allocation.AllocationDtos.QueueNight;
import com.family.camp.allocation.AllocationDtos.QueuePage;
import com.family.camp.allocation.AllocationDtos.QueueParticipant;
import com.family.camp.allocation.AllocationDtos.ReassignRequest;
import com.family.camp.allocation.AllocationDtos.ReleaseRequest;
import com.family.camp.allocation.AllocationDtos.RoomNight;
import com.family.camp.allocation.AllocationDtos.RoomOccupancy;
import com.family.camp.allocation.AllocationDtos.RoomOption;
import com.family.camp.audit.AuditAction;
import com.family.camp.audit.AuditService;
import com.family.camp.booking.Booking;
import com.family.camp.booking.ParticipantAccommodationNight;
import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;
import com.family.camp.common.persistence.RowLocks;
import com.family.camp.config.AppProperties;
import com.family.camp.notification.NotificationService;
import com.family.camp.inventory.AccommodationPool;
import com.family.camp.inventory.AccommodationType;
import com.family.camp.inventory.HoldService;
import com.family.camp.inventory.HoldService.PoolNight;
import com.family.camp.inventory.InventoryPool;
import com.family.camp.inventory.Room;
import com.family.camp.security.CurrentAdmin;

import jakarta.persistence.EntityManager;

/**
 * Manual room allocation, per participant per night (docs/07 §7, docs/17 §7.8). Never automatic.
 * Transaction: lock booking(s) → room(s) → inventory pool(s), each in ascending id; re-read the entitlement (live,
 * CONFIRMED, no active room); check room active, policy = pool (A5), type stock and physical capacity by counting
 * active allocations for that night under the room lock; insert; paid-unallocated −1 / allocated +1; audit.
 */
@Service
public class AllocationService {

    static final int MAX_PAGE_SIZE = 100;

    private final JdbcTemplate jdbc;
    private final EntityManager em;
    private final RowLocks locks;
    private final HoldService holdService;
    private final AuditService audit;
    private final NotificationService notifications;
    private final Clock clock;
    private final ZoneId zone;

    public AllocationService(JdbcTemplate jdbc, EntityManager em, RowLocks locks, HoldService holdService,
            AuditService audit, NotificationService notifications, Clock clock, AppProperties props) {
        this.jdbc = jdbc;
        this.em = em;
        this.locks = locks;
        this.holdService = holdService;
        this.audit = audit;
        this.notifications = notifications;
        this.clock = clock;
        this.zone = props.businessZone();
    }

    // ================================================================ queue

    /** show: waiting (default; at least one night without a room) | all. */
    @Transactional(readOnly = true)
    public QueuePage queue(String show, String pool, LocalDate night, String q, int page, int size) {
        int p = Math.max(page, 0);
        int s = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        StringBuilder where = new StringBuilder("""
                 WHERE n.status = 'CONFIRMED' AND b.booking_status = 'CONFIRMED' AND pa.participant_status = 'ACTIVE'""");
        List<Object> args = new ArrayList<>();
        if (pool != null && !pool.isBlank()) {
            where.append(" AND n.pool_code = ?");
            args.add(parse(AccommodationPool.class, pool, "pool").name());
        }
        if (night != null) {
            where.append(" AND n.night_date = ?");
            args.add(night);
        }
        String mode = show == null || show.isBlank() ? "waiting" : show.trim().toLowerCase();
        if (mode.equals("waiting")) {
            where.append(" AND a.id IS NULL");
        } else if (!mode.equals("all")) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, null, Map.of("show", "is not a valid value"));
        }
        if (q != null && !q.isBlank()) {
            String term = q.trim();
            where.append(" AND (pa.full_name LIKE ? ESCAPE '!' OR b.public_reference LIKE ? ESCAPE '!')");
            args.add("%" + likeEscape(term) + "%");
            args.add(likeEscape(term.toUpperCase()) + "%");
        }
        String from = """
                 FROM participant_accommodation_night n
                 JOIN participant pa ON pa.id = n.participant_id
                 JOIN booking b ON b.id = pa.booking_id
                 LEFT JOIN room_allocation a ON a.active_accommodation_night_id = n.id""";
        long total = jdbc.queryForObject("SELECT COUNT(DISTINCT pa.id) " + from + " " + where, Long.class, args.toArray());
        List<Object> pageArgs = new ArrayList<>(args);
        pageArgs.add(s);
        pageArgs.add((long) p * s);
        List<Long> ids = jdbc.queryForList("SELECT pa.id " + from + " " + where
                + " GROUP BY pa.id ORDER BY MIN(b.confirmed_at), MIN(b.id), MIN(pa.sort_order) LIMIT ? OFFSET ?",
                Long.class, pageArgs.toArray());
        Counts counts = jdbc.queryForObject("""
                SELECT (SELECT COUNT(*) FROM v_unallocated_queue),
                       (SELECT COUNT(*) FROM room_allocation WHERE status = 'ACTIVE')""",
                (rs, i) -> new Counts(rs.getLong(1), rs.getLong(2)));
        return new QueuePage(participants(ids), total, p, s, counts);
    }

    private List<QueueParticipant> participants(List<Long> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        String in = String.join(",", Collections.nCopies(ids.size(), "?"));
        Map<Long, QueueParticipant> byId = new LinkedHashMap<>();
        ids.forEach(id -> byId.put(id, null));
        Map<Long, List<QueueNight>> nights = new HashMap<>();
        jdbc.query("""
                SELECT pa.id, pa.full_name, pa.entered_age, pa.age_category, pa.gender, pa.church_name, pa.place,
                       pa.accommodation_preference, b.public_reference, n.id AS night_id, n.night_date,
                       n.accommodation_type, n.pool_code, a.id AS allocation_id, a.version AS allocation_version,
                       a.room_id, CONCAT(bl.name, ' / ', f.name, ' / ', r.room_code) AS room_label
                  FROM participant_accommodation_night n
                  JOIN participant pa ON pa.id = n.participant_id
                  JOIN booking b ON b.id = pa.booking_id
                  LEFT JOIN room_allocation a ON a.active_accommodation_night_id = n.id
                  LEFT JOIN room r ON r.id = a.room_id
                  LEFT JOIN floor f ON f.id = r.floor_id
                  LEFT JOIN building bl ON bl.id = f.building_id
                 WHERE n.status = 'CONFIRMED' AND pa.id IN (""" + in + ") ORDER BY n.night_date",
                rs -> {
                    long pid = rs.getLong("id");
                    if (byId.get(pid) == null) {
                        byId.put(pid, new QueueParticipant(pid, rs.getString("full_name"), rs.getInt("entered_age"),
                                rs.getString("age_category"), rs.getString("gender"), rs.getString("church_name"),
                                rs.getString("place"), rs.getString("public_reference"),
                                rs.getString("accommodation_type"), rs.getString("pool_code"),
                                rs.getString("accommodation_preference"), new ArrayList<>()));
                    }
                    nights.computeIfAbsent(pid, k -> new ArrayList<>()).add(new QueueNight(rs.getLong("night_id"),
                            rs.getObject("night_date", LocalDate.class), rs.getObject("allocation_id", Long.class),
                            rs.getObject("allocation_version", Integer.class), rs.getObject("room_id", Long.class),
                            rs.getString("room_label")));
                },
                ids.toArray());
        List<QueueParticipant> out = new ArrayList<>();
        byId.forEach((id, qp) -> {
            if (qp != null) {
                qp.nights().addAll(nights.getOrDefault(id, List.of()));
                out.add(qp);
            }
        });
        return out;
    }

    // ================================================================ rooms

    /** Active rooms whose policy matches the pool (A5), with use per night. */
    @Transactional(readOnly = true)
    public List<RoomOption> rooms(String pool) {
        AccommodationPool p = parse(AccommodationPool.class, pool, "pool");
        return roomOptions(" AND r.active AND r.gender_policy = ?", p.name());
    }

    @Transactional(readOnly = true)
    public RoomOccupancy roomOccupancy(long roomId) {
        List<RoomOption> room = roomOptions(" AND r.id = ?", roomId);
        if (room.isEmpty()) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        Map<LocalDate, List<Occupant>> byNight = new LinkedHashMap<>();
        campNights().forEach(n -> byNight.put(n, new ArrayList<>()));
        jdbc.query("""
                SELECT a.id, a.version, a.accommodation_night_id, a.night_date, a.accommodation_type, a.assigned_at,
                       a.assignment_note, pa.full_name, pa.entered_age, pa.gender, pa.age_category, b.public_reference,
                       ad.display_name
                  FROM room_allocation a
                  JOIN participant pa ON pa.id = a.participant_id
                  JOIN booking b ON b.id = pa.booking_id
                  JOIN admin_user ad ON ad.id = a.assigned_by
                 WHERE a.room_id = ? AND a.status = 'ACTIVE'
                 ORDER BY a.night_date, b.public_reference, pa.sort_order""",
                rs -> {
                    LocalDate night = rs.getObject("night_date", LocalDate.class);
                    byNight.computeIfAbsent(night, k -> new ArrayList<>()).add(new Occupant(rs.getLong("id"),
                            rs.getInt("version"), rs.getLong("accommodation_night_id"), rs.getString("full_name"),
                            rs.getInt("entered_age"), rs.getString("gender"), rs.getString("age_category"),
                            rs.getString("public_reference"), rs.getString("accommodation_type"),
                            ist(rs, "assigned_at"), rs.getString("display_name"), rs.getString("assignment_note")));
                },
                roomId);
        List<NightOccupants> nights = new ArrayList<>();
        byNight.forEach((n, list) -> nights.add(new NightOccupants(n, list)));
        return new RoomOccupancy(room.get(0), nights);
    }

    private List<RoomOption> roomOptions(String filter, Object arg) {
        List<LocalDate> campNights = campNights();
        Map<Long, Map<LocalDate, Integer>> used = new HashMap<>();
        jdbc.query("""
                SELECT a.room_id, a.night_date, COUNT(*) AS n FROM room_allocation a
                  JOIN room r ON r.id = a.room_id
                 WHERE a.status = 'ACTIVE' """ + filter + " GROUP BY a.room_id, a.night_date",
                rs -> {
                    used.computeIfAbsent(rs.getLong("room_id"), k -> new HashMap<>())
                            .put(rs.getObject("night_date", LocalDate.class), rs.getInt("n"));
                },
                arg);
        return jdbc.query("""
                SELECT r.id, bl.name AS building, f.name AS floor, r.room_code, r.gender_policy, r.physical_capacity,
                       r.bed_stock, r.mat_stock, r.notes
                  FROM room r JOIN floor f ON f.id = r.floor_id JOIN building bl ON bl.id = f.building_id
                 WHERE 1 = 1 """ + filter + " ORDER BY bl.sort_order, bl.name, f.sort_order, f.name, r.room_code",
                (rs, i) -> {
                    long id = rs.getLong("id");
                    int stock = rs.getInt("bed_stock") + rs.getInt("mat_stock"); // a room holds one type only (A4)
                    List<RoomNight> nights = new ArrayList<>();
                    for (LocalDate n : campNights) {
                        int allocated = used.getOrDefault(id, Map.of()).getOrDefault(n, 0);
                        nights.add(new RoomNight(n, allocated, Math.max(stock - allocated, 0)));
                    }
                    String building = rs.getString("building");
                    String floor = rs.getString("floor");
                    String code = rs.getString("room_code");
                    return new RoomOption(id, building, floor, code, building + " / " + floor + " / " + code,
                            rs.getString("gender_policy"), rs.getInt("physical_capacity"), stock, rs.getString("notes"),
                            nights);
                },
                arg);
    }

    private List<LocalDate> campNights() {
        return jdbc.queryForList("SELECT night_date FROM camp_night ORDER BY night_date", LocalDate.class);
    }

    // ================================================================ changes

    /**
     * Assigns one or more confirmed participant-nights to one room, all-or-nothing ("same room both nights",
     * or a family together).
     */
    @Transactional
    public List<AllocationView> allocate(AllocateRequest req) {
        Long adminId = CurrentAdmin.require().id();
        Set<Long> nightIds = new LinkedHashSet<>(req.accommodationNightIds());
        if (nightIds.size() != req.accommodationNightIds().size()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, null,
                    Map.of("accommodationNightIds", "must not repeat a night"));
        }
        lockBookings(nightIds);
        Room room = lockRooms(List.of(req.roomId())).get(0);

        List<ParticipantAccommodationNight> entitlements = new ArrayList<>();
        for (Long id : nightIds) {
            ParticipantAccommodationNight n = em.find(ParticipantAccommodationNight.class, id);
            if (n == null) {
                throw new BusinessException(ErrorCode.NOT_FOUND);
            }
            requireAllocatable(n);
            if (activeAllocationId(id) != null) {
                throw conflict("This participant already has a room for the night of " + n.getNightDate()
                        + ". Use change room instead.");
            }
            entitlements.add(n);
        }
        Map<LocalDate, Integer> adding = new HashMap<>();
        entitlements.forEach(n -> adding.merge(n.getNightDate(), 1, Integer::sum));
        for (ParticipantAccommodationNight n : entitlements) {
            requireRoomFits(room, n.getPoolCode(), n.getAccommodationType(), n.getNightDate(), adding.get(n.getNightDate()));
        }

        Map<Long, Integer> perPool = new HashMap<>();
        Map<PoolNight, Long> poolIds = holdService.poolIds();
        entitlements.forEach(n -> perPool.merge(poolIds.get(PoolNight.of(n)), 1, Integer::sum));
        List<InventoryPool> pools = locks.lockAll(InventoryPool.class, perPool.keySet());

        String note = blankToNull(req.note());
        List<RoomAllocation> created = new ArrayList<>();
        for (ParticipantAccommodationNight n : entitlements) {
            RoomAllocation a = new RoomAllocation(n.getId(), n.getParticipantId(), n.getNightDate(),
                    n.getAccommodationType(), n.getPoolCode(), room.getId(), adminId, note);
            em.persist(a);
            created.add(a);
        }
        for (InventoryPool p : pools) {
            if (p.getPaidUnallocatedQuantity() < perPool.get(p.getId())) {
                // Counters and detail rows disagree: refuse rather than corrupt them (docs/07 §11).
                throw conflict("Inventory counters for " + p.getNightDate() + " do not match the bookings. "
                        + "Check the inventory reconciliation before allocating.");
            }
            p.allocate(perPool.get(p.getId()));
        }
        em.flush();
        String label = label(room.getId());
        List<AllocationView> views = new ArrayList<>();
        for (RoomAllocation a : created) {
            Map<String, Object> after = new LinkedHashMap<>();
            after.put("participantId", a.getParticipantId());
            after.put("night", a.getNightDate().toString());
            after.put("type", a.getAccommodationType().name());
            after.put("room", label);
            audit.recordAdminForBooking(bookingOf(a.getParticipantId()), AuditAction.ROOM_ALLOCATED, "room_allocation", a.getId(), note, null, after);
            views.add(view(a, label));
        }
        queueRoomEmails(entitlements.stream().map(ParticipantAccommodationNight::getParticipantId).toList(),
                "alloc:" + created.get(0).getId());
        return views;
    }

    /** Moves one participant-night to another room: release + insert in one transaction; pool unchanged. */
    @Transactional
    public AllocationView reassign(long allocationId, ReassignRequest req) {
        Long adminId = CurrentAdmin.require().id();
        Long nightId = nightIdOf(allocationId);
        lockBookings(Set.of(nightId));
        Long oldRoomId = jdbc.queryForObject("SELECT room_id FROM room_allocation WHERE id = ?", Long.class, allocationId);
        if (oldRoomId.equals(req.roomId())) {
            throw conflict("The participant is already in this room.");
        }
        Map<Long, Room> rooms = new HashMap<>();
        lockRooms(List.of(oldRoomId, req.roomId())).forEach(r -> rooms.put(r.getId(), r));
        RoomAllocation old = em.find(RoomAllocation.class, allocationId);
        em.refresh(old);
        if (old.getVersion() != req.version()) {
            throw new BusinessException(ErrorCode.CONCURRENT_MODIFICATION);
        }
        if (!old.isActive()) {
            throw conflict("This allocation has already been released.");
        }
        ParticipantAccommodationNight n = em.find(ParticipantAccommodationNight.class, nightId);
        requireAllocatable(n);
        Room target = rooms.get(req.roomId());
        requireRoomFits(target, n.getPoolCode(), n.getAccommodationType(), n.getNightDate(), 1);

        String reason = req.reason().trim();
        Instant now = clock.instant();
        old.release(adminId, now, reason, null);
        em.flush(); // frees uk_allocation_one_active before the new row
        RoomAllocation next = new RoomAllocation(n.getId(), n.getParticipantId(), n.getNightDate(),
                n.getAccommodationType(), n.getPoolCode(), target.getId(), adminId, reason);
        em.persist(next);
        em.flush();
        old.linkReplacement(next.getId());
        em.flush();
        String from = label(oldRoomId);
        String to = label(target.getId());
        audit.recordAdminForBooking(bookingOf(n.getParticipantId()), AuditAction.ROOM_REALLOCATED, "room_allocation", next.getId(), reason,
                Map.of("allocationId", old.getId(), "room", from, "night", n.getNightDate().toString()),
                Map.of("allocationId", next.getId(), "room", to, "night", n.getNightDate().toString()));
        queueRoomEmails(List.of(n.getParticipantId()), "alloc:" + next.getId());
        return view(next, to);
    }

    /** Removes a room assignment; the place returns to paid-unallocated (still the participant's). */
    @Transactional
    public void release(long allocationId, ReleaseRequest req) {
        Long adminId = CurrentAdmin.require().id();
        Long nightId = nightIdOf(allocationId);
        lockBookings(Set.of(nightId));
        Long roomId = jdbc.queryForObject("SELECT room_id FROM room_allocation WHERE id = ?", Long.class, allocationId);
        lockRooms(List.of(roomId));
        RoomAllocation a = em.find(RoomAllocation.class, allocationId);
        em.refresh(a);
        if (a.getVersion() != req.version()) {
            throw new BusinessException(ErrorCode.CONCURRENT_MODIFICATION);
        }
        if (!a.isActive()) {
            throw conflict("This allocation has already been released.");
        }
        Long poolId = holdService.poolIds().get(new PoolNight(a.getNightDate(), a.getAccommodationType(), a.getPoolCode()));
        InventoryPool pool = locks.lock(InventoryPool.class, poolId);
        String reason = req.reason().trim();
        a.release(adminId, clock.instant(), reason, null);
        pool.unallocate(1);
        em.flush();
        audit.recordAdminForBooking(bookingOf(a.getParticipantId()), AuditAction.ROOM_ALLOCATION_RELEASED, "room_allocation", a.getId(), reason,
                Map.of("room", label(roomId), "night", a.getNightDate().toString(), "participantId", a.getParticipantId()),
                Map.of("status", "RELEASED"));
        queueRoomEmails(List.of(a.getParticipantId()), "release:" + a.getId());
    }

    private Long bookingOf(Long participantId) {
        return jdbc.queryForObject("SELECT booking_id FROM participant WHERE id = ?", Long.class, participantId);
    }

    /** D7 (approved: on each change): one room-details email per affected booking that gave an email address. */
    private void queueRoomEmails(List<Long> participantIds, String change) {
        String in = String.join(",", Collections.nCopies(participantIds.size(), "?"));
        jdbc.query("SELECT DISTINCT b.id, b.email FROM booking b JOIN participant p ON p.booking_id = b.id "
                + "WHERE p.id IN (" + in + ")", rs -> {
            notifications.queueRoomAllocationEmail(rs.getLong(1), rs.getString(2),
                    "ROOM_ALLOCATION:" + change + ":booking:" + rs.getLong(1));
        }, participantIds.toArray());
    }

    // ================================================================ checks

    private void requireAllocatable(ParticipantAccommodationNight n) {
        if (n.getStatus() != ParticipantAccommodationNight.Status.CONFIRMED) {
            throw conflict("Only paid, confirmed accommodation can be given a room (this night is "
                    + n.getStatus().name().toLowerCase().replace('_', ' ') + ").");
        }
    }

    /** Room lock held: active, policy matches the pool (A5), type stock and capacity for that night. */
    private void requireRoomFits(Room room, AccommodationPool pool, AccommodationType type, LocalDate night, int adding) {
        if (!room.isActive()) {
            throw conflict("Room " + room.getRoomCode() + " is inactive.");
        }
        if (room.getGenderPolicy() != pool) {
            throw conflict("Room " + room.getRoomCode() + " is a " + policyLabel(room.getGenderPolicy())
                    + " room; this place was booked in the " + policyLabel(pool) + " pool.");
        }
        int stock = type == AccommodationType.BED ? room.getBedStock() : room.getMatStock();
        Object[] used = jdbc.queryForObject("""
                SELECT COALESCE(SUM(accommodation_type = ?), 0), COUNT(*) FROM room_allocation
                 WHERE room_id = ? AND night_date = ? AND status = 'ACTIVE'""",
                (rs, i) -> new Object[] { rs.getInt(1), rs.getInt(2) }, type.name(), room.getId(), night);
        int sameType = (Integer) used[0];
        int total = (Integer) used[1];
        if (sameType + adding > stock) {
            throw conflict("Room " + room.getRoomCode() + " has " + Math.max(stock - sameType, 0) + " "
                    + (type == AccommodationType.BED ? "bed" : "mat") + " place(s) left on the night of " + night + ".");
        }
        if (total + adding > room.getPhysicalCapacity()) {
            throw conflict("Room " + room.getRoomCode() + " is full on the night of " + night + ".");
        }
    }

    private void lockBookings(Set<Long> nightIds) {
        String in = String.join(",", Collections.nCopies(nightIds.size(), "?"));
        List<Long> bookingIds = jdbc.queryForList("""
                SELECT DISTINCT pa.booking_id FROM participant_accommodation_night n
                  JOIN participant pa ON pa.id = n.participant_id WHERE n.id IN (""" + in + ")",
                Long.class, nightIds.toArray());
        if (bookingIds.isEmpty()) {
            throw new BusinessException(ErrorCode.NOT_FOUND);
        }
        for (Booking b : locks.lockAll(Booking.class, bookingIds)) {
            if (b.getBookingStatus() != Booking.Status.CONFIRMED) {
                throw conflict("Booking " + b.getPublicReference() + " is not confirmed.");
            }
        }
    }

    private List<Room> lockRooms(List<Long> ids) {
        for (Long id : ids) {
            if (em.find(Room.class, id) == null) {
                throw new BusinessException(ErrorCode.NOT_FOUND);
            }
        }
        return locks.lockAll(Room.class, new TreeSet<>(ids));
    }

    private Long nightIdOf(long allocationId) {
        return jdbc.queryForList("SELECT accommodation_night_id FROM room_allocation WHERE id = ?", Long.class, allocationId)
                .stream().findFirst().orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }

    private Long activeAllocationId(Long nightId) {
        return jdbc.queryForList("SELECT id FROM room_allocation WHERE active_accommodation_night_id = ?", Long.class, nightId)
                .stream().findFirst().orElse(null);
    }

    private String label(Long roomId) {
        return jdbc.queryForObject("""
                SELECT CONCAT(bl.name, ' / ', f.name, ' / ', r.room_code) FROM room r
                  JOIN floor f ON f.id = r.floor_id JOIN building bl ON bl.id = f.building_id WHERE r.id = ?""",
                String.class, roomId);
    }

    private static AllocationView view(RoomAllocation a, String label) {
        return new AllocationView(a.getId(), a.getVersion(), a.getAccommodationNightId(), a.getParticipantId(),
                a.getNightDate(), a.getRoomId(), label);
    }

    private static String policyLabel(AccommodationPool p) {
        return switch (p) {
            case MALE -> "men's dormitory";
            case FEMALE -> "women's dormitory";
            case FAMILY -> "family (beds)";
        };
    }

    private static BusinessException conflict(String message) {
        return new BusinessException(ErrorCode.ROOM_ALLOCATION_CONFLICT, message);
    }

    private static <E extends Enum<E>> E parse(Class<E> type, String value, String field) {
        try {
            return Enum.valueOf(type, value.trim().toUpperCase());
        } catch (IllegalArgumentException | NullPointerException e) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, null, Map.of(field, "is not a valid value"));
        }
    }

    private static String likeEscape(String s) {
        return s.replace("!", "!!").replace("%", "!%").replace("_", "!_");
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    private OffsetDateTime ist(ResultSet rs, String column) throws SQLException {
        LocalDateTime t = rs.getObject(column, LocalDateTime.class);
        return t == null ? null : t.atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toOffsetDateTime();
    }
}
