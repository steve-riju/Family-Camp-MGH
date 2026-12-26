package com.family.camp.booking;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.family.camp.allocation.RoomAllocation;
import com.family.camp.audit.AuditAction;
import com.family.camp.audit.AuditService;
import com.family.camp.booking.BookingChangeDtos.CancelRequest;
import com.family.camp.booking.BookingChangeDtos.ChangePreview;
import com.family.camp.booking.BookingChangeDtos.ChangeResult;
import com.family.camp.booking.BookingChangeDtos.EditRequest;
import com.family.camp.booking.BookingChangeDtos.ModificationView;
import com.family.camp.booking.BookingChangeDtos.ParticipantEdit;
import com.family.camp.booking.BookingChangeDtos.WaiveRequest;
import com.family.camp.booking.PublicBookingDtos.BookingDetails;
import com.family.camp.booking.PublicBookingDtos.ParticipantRequest;
import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;
import com.family.camp.common.persistence.RowLocks;
import com.family.camp.config.AppProperties;
import com.family.camp.inventory.AccommodationPool;
import com.family.camp.inventory.AccommodationType;
import com.family.camp.inventory.HoldService;
import com.family.camp.inventory.HoldService.PoolNight;
import com.family.camp.inventory.InventoryPool;
import com.family.camp.inventory.Room;
import com.family.camp.notification.EmailOutbox;
import com.family.camp.notification.EmailRenderer;
import com.family.camp.notification.NotificationService;
import com.family.camp.pricing.PricingVersion;
import com.family.camp.security.CurrentAdmin;
import com.family.camp.settings.CampDate;
import com.family.camp.settings.CampDateRepository;
import com.family.camp.settings.CampNight;
import com.family.camp.settings.CampNightRepository;

import jakarta.persistence.EntityManager;

/**
 * D9 admin edits and cancellations of confirmed bookings (docs/05 §7 and §9, docs/06 §4, docs/10 §4.2).
 * <ul>
 * <li>Every change is previewed first: previous, revised and difference, each change, rooms released and any
 * place that is no longer available.</li>
 * <li>Prices come from the booking's own locked pricing version. A price change writes snapshot revision n+1;
 * revision 1 is never touched.</li>
 * <li>Every change writes a booking_modification. A difference is only recorded (to collect or to refund) and is
 * settled by a linked manual collection or refund record, or waived with a reason. Nothing is charged or
 * refunded automatically.</li>
 * <li>Inventory: a removed night releases its place (and its room); an added night needs a free place and never
 * overbooks. Lock order booking → room → inventory_pool (ids ascending).</li>
 * </ul>
 */
@Service
public class BookingChangeService {

    private static final DateTimeFormatter SHORT = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);

    private final JdbcTemplate jdbc;
    private final EntityManager em;
    private final RowLocks locks;
    private final HoldService holdService;
    private final BookingRequestValidator validator;
    private final CampDateRepository campDates;
    private final CampNightRepository campNights;
    private final AuditService audit;
    private final NotificationService notifications;
    private final DuplicateService duplicates;
    private final Clock clock;
    private final ZoneId zone;

    public BookingChangeService(JdbcTemplate jdbc, EntityManager em, RowLocks locks, HoldService holdService,
            BookingRequestValidator validator, CampDateRepository campDates, CampNightRepository campNights,
            AuditService audit, NotificationService notifications, Clock clock, AppProperties props,
            DuplicateService duplicates) {
        this.duplicates = duplicates;
        this.jdbc = jdbc;
        this.em = em;
        this.locks = locks;
        this.holdService = holdService;
        this.validator = validator;
        this.campDates = campDates;
        this.campNights = campNights;
        this.audit = audit;
        this.notifications = notifications;
        this.clock = clock;
        this.zone = props.businessZone();
    }

    // ================================================================ edit

    @Transactional(readOnly = true)
    public ChangePreview previewEdit(String reference, EditRequest req) {
        Booking booking = requireChangeable(find(reference));
        EditPlan plan = planEdit(booking, req);
        return preview(booking.getPayableTotalPaise(), plan.price().payableTotal(), plan.changes(), plan.roomsReleased(),
                shortages(plan.needed(), false));
    }

    @Transactional
    public ChangeResult applyEdit(String reference, EditRequest req) {
        Long adminId = CurrentAdmin.require().id();
        Booking booking = lockForChange(reference, req.version());
        String reason = requireReason(req.reason());
        EditPlan plan = planEdit(booking, req);
        if (plan.changes().isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Nothing was changed.");
        }
        Map<Long, InventoryPool> pools = lockRoomsAndPools(plan.release().values(), plan.poolIds());
        List<String> unavailable = shortages(plan.needed(), true);
        if (!unavailable.isEmpty()) {
            throw new BusinessException(ErrorCode.INVENTORY_UNAVAILABLE,
                    "Not enough places: " + String.join("; ", unavailable) + ".");
        }
        Instant now = clock.instant();
        long previousPayable = booking.getPayableTotalPaise();
        int previousRevision = booking.getCurrentPriceRevision();

        releaseNights(plan.cancel(), plan.release(), pools, adminId, now, reason);

        // Participants: update in place (identity kept), then add new ones.
        Map<Long, Participant> byId = plan.active().stream().collect(Collectors.toMap(Participant::getId, p -> p));
        List<Long> ids = new ArrayList<>(plan.ids());
        int nextSort = jdbc.queryForObject("SELECT COALESCE(MAX(sort_order), 0) FROM participant WHERE booking_id = ?",
                Integer.class, booking.getId());
        for (ValidatedBooking.Participant v : plan.vb().participants()) {
            Long id = ids.get(v.index());
            if (id == null) {
                Participant p = new Participant(booking, (short) ++nextSort, v.fullName(), (short) v.age(), v.ageCategory(),
                        v.gender(), v.churchName(), v.place(), v.accommodationType(), v.matDormitory(),
                        v.accommodationPreference());
                em.persist(p);
                em.flush();
                ids.set(v.index(), p.getId());
            } else {
                byId.get(id).update(v.fullName(), (short) v.age(), v.ageCategory(), v.gender(), v.churchName(), v.place(),
                        v.accommodationType(), v.matDormitory(), v.accommodationPreference());
            }
        }
        em.flush();
        for (ValidatedBooking.Participant v : plan.vb().participants()) {
            Long id = ids.get(v.index());
            Set<LocalDate> before = plan.attendance().getOrDefault(id, Set.of());
            for (LocalDate d : before) {
                if (!v.attendanceDates().contains(d)) {
                    jdbc.update("DELETE FROM participant_attendance WHERE participant_id = ? AND camp_date = ?", id, d);
                }
            }
            for (LocalDate d : v.attendanceDates()) {
                if (!before.contains(d)) {
                    jdbc.update("INSERT INTO participant_attendance (participant_id, camp_date) VALUES (?, ?)", id, d);
                }
            }
        }
        Map<PoolNight, Long> poolIds = holdService.poolIds();
        for (NewNight n : plan.add()) {
            ParticipantAccommodationNight row = new ParticipantAccommodationNight(ids.get(n.index()), n.night(), n.type(), n.pool());
            em.persist(row);
            row.settle(ParticipantAccommodationNight.Status.CONFIRMED);
            pools.get(poolIds.get(new PoolNight(n.night(), n.type(), n.pool()))).reservePaid(1);
        }
        em.flush();

        Integer newRevision = null;
        if (plan.priceChanged()) {
            newRevision = previousRevision + 1;
            writeRevision(booking, newRevision, plan.pricing().getId(), plan.price(), ids, adminId);
        }
        ValidatedBooking vb = plan.vb();
        booking.updateContact(vb.primaryMobile(), vb.additionalMobile(), vb.email());
        em.flush();

        BookingModification mod = record(booking, BookingModification.Type.EDIT, reason, previousRevision, newRevision,
                previousPayable, adminId);
        Map<String, Object> after = summary(booking, mod, plan.changes(), plan.roomsReleased());
        audit.recordAdminForBooking(booking.getId(), AuditAction.BOOKING_EDITED, "booking", booking.getPublicReference(),
                reason, Map.of("payablePaise", previousPayable), after);
        notifications.queueEmail(booking.getId(), EmailOutbox.Template.BOOKING_MODIFIED, booking.getEmail(),
                "BOOKING_MODIFIED:mod:" + mod.getId());
        duplicates.notifyIfSuspected(booking.getId(), booking.getPublicReference()); // D6: names/ages may now match
        ChangePreview p = preview(previousPayable, booking.getPayableTotalPaise(), plan.changes(), plan.roomsReleased(), List.of());
        return new ChangeResult(mod.getId(), p.difference(), p.settlement(), p);
    }

    private record NewNight(int index, LocalDate night, AccommodationType type, AccommodationPool pool) {
    }

    private record Alloc(long id, long roomId, String roomCode) {
    }

    private record EditPlan(List<Participant> active, ValidatedBooking vb, List<Long> ids, PricingVersion pricing,
            PriceCalculator.Breakdown price, boolean priceChanged, List<ParticipantAccommodationNight> cancel,
            Map<Long, Alloc> release, List<NewNight> add, Map<PoolNight, Integer> needed, Set<Long> poolIds,
            Map<Long, Set<LocalDate>> attendance, List<String> changes, List<String> roomsReleased) {
    }

    private EditPlan planEdit(Booking booking, EditRequest req) {
        List<Participant> active = activeParticipants(booking.getId());
        Map<Long, Participant> byId = active.stream().collect(Collectors.toMap(Participant::getId, p -> p));
        Set<Long> seen = new HashSet<>();
        Map<String, String> errors = new LinkedHashMap<>();
        for (int i = 0; i < req.participants().size(); i++) {
            Long id = req.participants().get(i).participantId();
            if (id != null && (!byId.containsKey(id) || !seen.add(id))) {
                errors.put("participants[" + i + "].participantId", "not a current participant of this booking");
            }
        }
        if (errors.isEmpty() && !seen.containsAll(byId.keySet())) {
            errors.put("participants", "List every current participant. To remove someone, cancel that participant.");
        }
        if (!errors.isEmpty()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, ErrorCode.VALIDATION_ERROR.defaultMessage(), errors);
        }

        PricingVersion pricing = em.find(PricingVersion.class, booking.getPricingVersionId());
        boolean keepContact = req.primaryMobile() == null && req.additionalMobile() == null && req.email() == null;
        String primary = keepContact ? booking.getPrimaryMobile() : req.primaryMobile();
        BookingDetails details = new BookingDetails(primary, primary,
                keepContact ? booking.getAdditionalMobile() : req.additionalMobile(),
                keepContact ? booking.getEmail() : req.email(), booking.getPreferredLanguage(), req.participants().stream().map(BookingChangeService::asRequest).toList(),
                Boolean.TRUE, req.subsidyOptOut() == null ? booking.isSubsidyOptOut() : req.subsidyOptOut(),
                req.giftPaise() == null ? booking.getGiftPaise() : req.giftPaise());
        ValidatedBooking vb = validator.validate(details, pricing.getChildMaxAge(),
                campDates.findAllByOrderBySortOrderAsc().stream().map(CampDate::getCampDate).toList(),
                campNights.findAllByOrderBySortOrderAsc().stream().map(CampNight::getNightDate).toList());
        PriceCalculator.Breakdown price = PriceCalculator.calculate(pricing, vb.participants(), validator.priceOptions(details));

        List<Long> ids = req.participants().stream().map(ParticipantEdit::participantId).collect(Collectors.toCollection(ArrayList::new));
        Map<Long, List<ParticipantAccommodationNight>> nights = liveNights(byId.keySet());
        Map<Long, Alloc> allocations = activeAllocations(byId.keySet());
        Map<Long, Set<LocalDate>> attendance = attendance(byId.keySet());

        List<String> changes = new ArrayList<>();
        if (!Objects.equals(vb.primaryMobile(), booking.getPrimaryMobile())) {
            changes.add("Primary mobile changed");
        }
        if (!Objects.equals(vb.additionalMobile(), booking.getAdditionalMobile())) {
            changes.add("Alternative mobile changed");
        }
        if (!Objects.equals(vb.email(), booking.getEmail())) {
            changes.add("Email changed");
        }
        List<ParticipantAccommodationNight> cancel = new ArrayList<>();
        Map<Long, Alloc> release = new LinkedHashMap<>();
        List<NewNight> add = new ArrayList<>();
        List<String> roomsReleased = new ArrayList<>();
        boolean priceChanged = false;
        if (price.subsidyOptOut() != booking.isSubsidyOptOut()) {
            priceChanged = true;
            changes.add(price.subsidyOptOut() ? "Subsidy choice: full accommodation amount without the MGH subsidy"
                    : "Subsidy choice: subsidised accommodation amount");
        }
        if (price.gift() != booking.getGiftPaise()) {
            priceChanged = true;
            changes.add("Gift offering: " + EmailRenderer.rupees(booking.getGiftPaise()) + " → " + EmailRenderer.rupees(price.gift()));
        }
        for (ValidatedBooking.Participant v : vb.participants()) {
            Long id = ids.get(v.index());
            if (id == null) {
                priceChanged = true;
                changes.add("Add " + v.fullName() + " (" + v.age() + ", " + attendingText(v.attendanceDates()) + ", "
                        + accommodationText(v.accommodationType(), v.pool(), v.nights()) + ")");
                v.nights().forEach(n -> add.add(new NewNight(v.index(), n, v.accommodationType(), v.pool())));
                continue;
            }
            Participant p = byId.get(id);
            String who = p.getFullName();
            diff(changes, who, "name", p.getFullName(), v.fullName());
            diff(changes, who, "age", String.valueOf(p.getEnteredAge()), String.valueOf(v.age()));
            diff(changes, who, "gender", label(p.getGender().name()), label(v.gender().name()));
            diff(changes, who, "church", p.getChurchName(), v.churchName());
            diff(changes, who, "place", p.getPlace(), v.place());
            diff(changes, who, "accommodation preference", Objects.toString(p.getAccommodationPreference(), "none"),
                    Objects.toString(v.accommodationPreference(), "none"));
            Set<LocalDate> was = attendance.getOrDefault(id, Set.of());
            if (!was.equals(new TreeSet<>(v.attendanceDates()))) {
                changes.add(who + ": attending " + attendingText(new ArrayList<>(new TreeSet<>(was))) + " → "
                        + attendingText(v.attendanceDates()));
            }
            if (p.getAgeCategory() != v.ageCategory()) {
                priceChanged = true;
            }
            List<ParticipantAccommodationNight> current = nights.getOrDefault(id, List.of());
            Set<LocalDate> kept = new HashSet<>();
            for (ParticipantAccommodationNight n : current) {
                if (n.getAccommodationType() == v.accommodationType() && n.getPoolCode() == v.pool()
                        && v.nights().contains(n.getNightDate())) {
                    kept.add(n.getNightDate());
                } else {
                    cancel.add(n);
                    Alloc a = allocations.get(n.getId());
                    if (a != null) {
                        release.put(n.getId(), a);
                        roomsReleased.add(who + ": room " + a.roomCode() + ", night of " + n.getNightDate().format(SHORT));
                    }
                }
            }
            for (LocalDate night : v.nights()) {
                if (!kept.contains(night)) {
                    add.add(new NewNight(v.index(), night, v.accommodationType(), v.pool()));
                }
            }
            boolean accommodationChanged = kept.size() != current.size() || kept.size() != v.nights().size();
            if (accommodationChanged) {
                priceChanged = true;
                AccommodationType oldType = current.isEmpty() ? null : current.get(0).getAccommodationType();
                AccommodationPool oldPool = current.isEmpty() ? null : current.get(0).getPoolCode();
                changes.add(who + ": accommodation " + accommodationText(oldType, oldPool,
                        current.stream().map(ParticipantAccommodationNight::getNightDate).sorted().toList()) + " → "
                        + accommodationText(v.accommodationType(), v.pool(), v.nights()));
            }
        }

        // Places needed per pool-night after this change's own releases.
        Map<PoolNight, Long> poolIdMap = holdService.poolIds();
        Map<PoolNight, Integer> needed = new LinkedHashMap<>();
        add.forEach(n -> needed.merge(new PoolNight(n.night(), n.type(), n.pool()), 1, Integer::sum));
        cancel.forEach(n -> needed.computeIfPresent(PoolNight.of(n), (k, v) -> v - 1));
        needed.values().removeIf(v -> v <= 0);
        Set<Long> poolIds = new TreeSet<>();
        add.forEach(n -> poolIds.add(requirePool(poolIdMap, new PoolNight(n.night(), n.type(), n.pool()))));
        cancel.forEach(n -> poolIds.add(requirePool(poolIdMap, PoolNight.of(n))));
        return new EditPlan(active, vb, ids, pricing, price, priceChanged, cancel, release, add, needed, poolIds, attendance,
                changes, roomsReleased);
    }

    // ================================================================ cancel

    @Transactional(readOnly = true)
    public ChangePreview previewCancel(String reference, CancelRequest req) {
        Booking booking = requireChangeable(find(reference));
        CancelPlan plan = planCancel(booking, req);
        return preview(booking.getPayableTotalPaise(), plan.revised().payable(), plan.changes(), plan.roomsReleased(), List.of());
    }

    @Transactional
    public ChangeResult applyCancel(String reference, CancelRequest req) {
        Long adminId = CurrentAdmin.require().id();
        Booking booking = lockForChange(reference, req.version());
        String reason = requireReason(req.reason());
        CancelPlan plan = planCancel(booking, req);
        Map<PoolNight, Long> poolIdMap = holdService.poolIds();
        Set<Long> poolIds = plan.nights().stream().map(n -> requirePool(poolIdMap, PoolNight.of(n))).collect(Collectors.toSet());
        Map<Long, InventoryPool> pools = lockRoomsAndPools(plan.release().values(), poolIds);
        Instant now = clock.instant();
        long previousPayable = booking.getPayableTotalPaise();
        int previousRevision = booking.getCurrentPriceRevision();

        releaseNights(plan.nights(), plan.release(), pools, adminId, now, reason);
        plan.targets().forEach(p -> p.cancel(now));
        em.flush();

        int newRevision = previousRevision + 1;
        PriceTotals t = plan.revised();
        BookingPriceSnapshot snapshot = BookingPriceSnapshot.revision(booking.getId(), newRevision, plan.pricingVersionId(),
                t, adminId);
        em.persist(snapshot);
        for (ParticipantCharge old : plan.keep()) {
            ParticipantCharge charge = new ParticipantCharge(snapshot, old.getParticipantId(), old.getEnteredAge(),
                    old.getAgeCategory(), old.getAccommodationType(), old.getNightCount(), old.getRegistrationFeePaise(),
                    old.getAccommodationGrossPaise(), old.getAccommodationSubsidyPaise(),
                    old.getAccommodationSubsidyWaivedPaise());
            em.persist(charge);
            for (ChargeLine line : plan.keepLines().getOrDefault(old.getId(), List.of())) {
                em.persist(new ChargeLine(charge, line.getLineType(), line.getNightDate(), line.getAccommodationType(),
                        line.getGrossPaise(), line.getSubsidyPaise(), line.getSubsidyWaivedPaise()));
            }
        }
        booking.applyRevision(newRevision, t);
        if (plan.whole()) {
            booking.cancel(now);
        }
        em.flush();

        BookingModification mod = record(booking, plan.whole() ? BookingModification.Type.CANCEL_BOOKING
                : BookingModification.Type.CANCEL_PARTICIPANTS, reason, previousRevision, newRevision, previousPayable, adminId);
        Map<String, Object> after = summary(booking, mod, plan.changes(), plan.roomsReleased());
        audit.recordAdminForBooking(booking.getId(), plan.whole() ? AuditAction.BOOKING_CANCELLED
                : AuditAction.PARTICIPANTS_CANCELLED, "booking", booking.getPublicReference(), reason,
                Map.of("payablePaise", previousPayable), after);
        notifications.queueEmail(booking.getId(), plan.whole() ? EmailOutbox.Template.BOOKING_CANCELLED
                : EmailOutbox.Template.BOOKING_MODIFIED, booking.getEmail(),
                (plan.whole() ? "BOOKING_CANCELLED" : "BOOKING_MODIFIED") + ":mod:" + mod.getId());
        ChangePreview p = preview(previousPayable, booking.getPayableTotalPaise(), plan.changes(), plan.roomsReleased(), List.of());
        return new ChangeResult(mod.getId(), p.difference(), p.settlement(), p);
    }

    private record CancelPlan(boolean whole, List<Participant> targets, List<ParticipantAccommodationNight> nights,
            Map<Long, Alloc> release, Long pricingVersionId, List<ParticipantCharge> keep,
            Map<Long, List<ChargeLine>> keepLines, PriceTotals revised, List<String> changes, List<String> roomsReleased) {
    }

    private CancelPlan planCancel(Booking booking, CancelRequest req) {
        List<Participant> active = activeParticipants(booking.getId());
        Map<Long, Participant> byId = active.stream().collect(Collectors.toMap(Participant::getId, p -> p));
        List<Long> requested = req.participantIds() == null ? List.of() : req.participantIds();
        if (requested.stream().anyMatch(id -> !byId.containsKey(id)) || new HashSet<>(requested).size() != requested.size()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, ErrorCode.VALIDATION_ERROR.defaultMessage(),
                    Map.of("participantIds", "Choose current participants of this booking, each once."));
        }
        boolean whole = requested.isEmpty() || requested.size() == active.size();
        List<Participant> targets = whole ? active : requested.stream().map(byId::get).toList();
        Set<Long> targetIds = targets.stream().map(Participant::getId).collect(Collectors.toSet());

        List<ParticipantAccommodationNight> nights = liveNights(targetIds).values().stream().flatMap(List::stream).toList();
        Map<Long, Alloc> allocations = activeAllocations(targetIds);
        Map<Long, String> names = targets.stream().collect(Collectors.toMap(Participant::getId, Participant::getFullName));
        Map<Long, Alloc> release = new LinkedHashMap<>();
        List<String> roomsReleased = new ArrayList<>();
        for (ParticipantAccommodationNight n : nights) {
            Alloc a = allocations.get(n.getId());
            if (a != null) {
                release.put(n.getId(), a);
                roomsReleased.add(names.get(n.getParticipantId()) + ": room " + a.roomCode() + ", night of "
                        + n.getNightDate().format(SHORT));
            }
        }

        BookingPriceSnapshot current = em.createQuery(
                "select s from BookingPriceSnapshot s where s.bookingId = :b and s.revisionNo = :r", BookingPriceSnapshot.class)
                .setParameter("b", booking.getId()).setParameter("r", booking.getCurrentPriceRevision()).getSingleResult();
        List<ParticipantCharge> keep = em.createQuery(
                "select c from ParticipantCharge c where c.snapshot = :s order by c.id", ParticipantCharge.class)
                .setParameter("s", current).getResultList().stream()
                .filter(c -> byId.containsKey(c.getParticipantId()) && !targetIds.contains(c.getParticipantId())).toList();
        Map<Long, List<ChargeLine>> lines = keep.isEmpty() ? Map.of() : em.createQuery(
                "select l from ChargeLine l where l.participantCharge in :c order by l.id", ChargeLine.class)
                .setParameter("c", keep).getResultList().stream()
                .collect(Collectors.groupingBy(l -> l.getParticipantCharge().getId(), TreeMap::new, Collectors.toList()));
        long keptGross = keep.stream().mapToLong(ParticipantCharge::getAccommodationGrossPaise).sum();
        // The gift stays with the booking even when everyone is cancelled: it is never refunded (approved, V13).
        PriceTotals revised = new PriceTotals(keep.stream().mapToLong(ParticipantCharge::getRegistrationFeePaise).sum(),
                keptGross, keep.stream().mapToLong(ParticipantCharge::getAccommodationSubsidyPaise).sum(),
                booking.isSubsidyOptOut() && keptGross > 0,
                keep.stream().mapToLong(ParticipantCharge::getAccommodationSubsidyWaivedPaise).sum(), booking.getGiftPaise());

        List<String> changes = new ArrayList<>();
        if (whole) {
            changes.add("Cancel the whole booking (" + active.size() + (active.size() == 1 ? " participant" : " participants") + ")");
        } else {
            targets.forEach(p -> changes.add("Cancel " + p.getFullName()));
        }
        if (!nights.isEmpty()) {
            changes.add(nights.size() + (nights.size() == 1 ? " accommodation night is" : " accommodation nights are")
                    + " released");
        }
        return new CancelPlan(whole, targets, nights, release, current.getPricingVersionId(), keep, lines, revised, changes,
                roomsReleased);
    }

    // ================================================================ settlement

    /** The admin decides the rest of a recorded difference will not be collected or refunded. */
    @Transactional
    public ModificationView waive(long modificationId, WaiveRequest req) {
        Long adminId = CurrentAdmin.require().id();
        Long bookingId = jdbc.queryForList("SELECT booking_id FROM booking_modification WHERE id = ?", Long.class, modificationId)
                .stream().findFirst().orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        locks.lock(Booking.class, bookingId);
        BookingModification mod = locks.lock(BookingModification.class, modificationId);
        if (mod.getVersion() != req.version()) {
            throw new BusinessException(ErrorCode.CONCURRENT_MODIFICATION);
        }
        if (!mod.isPending()) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "This difference is already settled.");
        }
        String before = mod.getSettlementStatus().name();
        long outstanding = outstanding(mod.getId(), before, mod.getRevisedPayablePaise() - mod.getPreviousPayablePaise());
        mod.waive(adminId, clock.instant(), req.reason().trim());
        em.flush();
        audit.recordAdminForBooking(bookingId, AuditAction.DIFFERENCE_WAIVED, "booking_modification", mod.getId(),
                req.reason().trim(), Map.of("settlementStatus", before, "outstandingPaise", outstanding),
                Map.of("settlementStatus", "WAIVED"));
        return modifications(bookingId).stream().filter(m -> m.id() == modificationId).findFirst().orElseThrow();
    }

    @Transactional(readOnly = true)
    public List<ModificationView> modifications(long bookingId) {
        return jdbc.query("""
                SELECT m.id, m.modification_type, m.reason, m.previous_payable_paise, m.revised_payable_paise,
                       m.difference_paise, m.settlement_status, m.settlement_note, u.display_name, m.created_at,
                       m.settled_at, m.version
                  FROM booking_modification m JOIN admin_user u ON u.id = m.modified_by
                 WHERE m.booking_id = ? ORDER BY m.created_at, m.id""",
                (rs, i) -> new ModificationView(rs.getLong("id"), rs.getString("modification_type"), rs.getString("reason"),
                        rs.getLong("previous_payable_paise"), rs.getLong("revised_payable_paise"),
                        rs.getLong("difference_paise"), rs.getString("settlement_status"),
                        outstanding(rs.getLong("id"), rs.getString("settlement_status"), rs.getLong("difference_paise")),
                        rs.getString("settlement_note"), rs.getString("display_name"), ist(rs.getObject("created_at", LocalDateTime.class)),
                        ist(rs.getObject("settled_at", LocalDateTime.class)), rs.getInt("version")),
                bookingId);
    }

    /** Still to collect or refund on a pending difference, after linked collections or refund records. */
    long outstanding(long modificationId, String status, long difference) {
        if ("PENDING_COLLECTION".equals(status)) {
            Long got = jdbc.queryForObject("SELECT COALESCE(SUM(amount_paise), 0) FROM manual_collection "
                    + "WHERE booking_modification_id = ?", Long.class, modificationId);
            return Math.max(difference - got, 0);
        }
        if ("PENDING_REFUND".equals(status)) {
            Long back = jdbc.queryForObject("SELECT COALESCE(SUM(amount_paise), 0) FROM refund_record "
                    + "WHERE booking_modification_id = ? AND status IN ('PENDING','PROCESSED')", Long.class, modificationId);
            return Math.max(-difference - back, 0);
        }
        return 0;
    }

    // ================================================================ shared steps

    private Booking find(String reference) {
        String ref = reference == null ? "" : reference.strip().toUpperCase(Locale.ROOT);
        Long id = jdbc.queryForList("SELECT id FROM booking WHERE public_reference = ?", Long.class, ref).stream()
                .findFirst().orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND, "Booking not found"));
        return em.find(Booking.class, id);
    }

    private static Booking requireChangeable(Booking b) {
        if (b.getBookingStatus() != Booking.Status.CONFIRMED) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, switch (b.getBookingStatus()) {
                case PAYMENT_REVIEW -> "Resolve this booking's payment review before changing it.";
                case CANCELLED -> "This booking is cancelled.";
                default -> "Only paid, confirmed bookings can be changed.";
            });
        }
        return b;
    }

    private Booking lockForChange(String reference, Integer version) {
        Booking booking = locks.lock(Booking.class, find(reference).getId());
        requireChangeable(booking);
        if (version == null || booking.getVersion() != version) {
            throw new BusinessException(ErrorCode.CONCURRENT_MODIFICATION);
        }
        return booking;
    }

    private static String requireReason(String reason) {
        if (reason == null || reason.isBlank()) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, ErrorCode.VALIDATION_ERROR.defaultMessage(),
                    Map.of("reason", "Give a reason for this change"));
        }
        return reason.trim();
    }

    /** Rooms first, then pools, each in ascending id order (docs/17 §7.1). */
    private Map<Long, InventoryPool> lockRoomsAndPools(java.util.Collection<Alloc> releases, Set<Long> poolIds) {
        locks.lockAll(Room.class, releases.stream().map(Alloc::roomId).toList());
        Map<Long, InventoryPool> pools = new HashMap<>();
        locks.lockAll(InventoryPool.class, poolIds).forEach(p -> pools.put(p.getId(), p));
        return pools;
    }

    /** Releases rooms (history kept), cancels the nights and returns their places to the pools. */
    private void releaseNights(List<ParticipantAccommodationNight> nights, Map<Long, Alloc> release,
            Map<Long, InventoryPool> pools, Long adminId, Instant now, String reason) {
        Map<PoolNight, Long> poolIds = holdService.poolIds();
        for (ParticipantAccommodationNight n : nights) {
            InventoryPool pool = pools.get(poolIds.get(PoolNight.of(n)));
            Alloc a = release.get(n.getId());
            if (a != null) {
                RoomAllocation allocation = em.find(RoomAllocation.class, a.id());
                allocation.release(adminId, now, reason, null);
                pool.releaseAllocated(1);
            } else {
                pool.releasePaid(1);
            }
            em.flush();
            n.cancelByAdmin();
        }
        em.flush();
    }

    private void writeRevision(Booking booking, int revision, Long pricingVersionId, PriceCalculator.Breakdown price,
            List<Long> ids, Long adminId) {
        BookingPriceSnapshot snapshot = BookingPriceSnapshot.revision(booking.getId(), revision, pricingVersionId,
                price.totals(), adminId);
        em.persist(snapshot);
        for (PriceCalculator.ParticipantPrice pp : price.participants()) {
            ValidatedBooking.Participant p = pp.participant();
            ParticipantCharge charge = new ParticipantCharge(snapshot, ids.get(p.index()), (short) p.age(), p.ageCategory(),
                    p.accommodationType(), p.nights().size(), pp.registrationFee(), pp.accommodationGross(),
                    pp.accommodationSubsidy(), pp.accommodationSubsidyWaived());
            em.persist(charge);
            for (PriceCalculator.Line line : pp.lines()) {
                em.persist(new ChargeLine(charge, ChargeLine.LineType.valueOf(line.lineType()), line.nightDate(), line.type(),
                        line.gross(), line.subsidy(), line.subsidyWaived()));
            }
        }
        booking.applyRevision(revision, price.totals());
    }

    private BookingModification record(Booking booking, BookingModification.Type type, String reason, int previousRevision,
            Integer newRevision, long previousPayable, Long adminId) {
        long difference = booking.getPayableTotalPaise() - previousPayable;
        BookingModification mod = new BookingModification(booking.getId(), type, reason, previousRevision, newRevision,
                previousPayable, booking.getPayableTotalPaise(), BookingModification.SettlementStatus.valueOf(settlement(difference)),
                adminId);
        em.persist(mod);
        em.flush();
        return mod;
    }

    private static Map<String, Object> summary(Booking booking, BookingModification mod, List<String> changes,
            List<String> roomsReleased) {
        Map<String, Object> after = new LinkedHashMap<>();
        after.put("payablePaise", booking.getPayableTotalPaise());
        after.put("differencePaise", mod.getRevisedPayablePaise() - mod.getPreviousPayablePaise());
        after.put("settlementStatus", mod.getSettlementStatus().name());
        after.put("bookingModificationId", mod.getId());
        after.put("bookingStatus", booking.getBookingStatus().name());
        after.put("changes", changes);
        after.put("roomsReleased", roomsReleased);
        return after;
    }

    private static ChangePreview preview(long previous, long revised, List<String> changes, List<String> roomsReleased,
            List<String> unavailable) {
        long difference = revised - previous;
        return new ChangePreview(previous, revised, difference, settlement(difference), changes, roomsReleased, unavailable,
                unavailable.isEmpty() && !changes.isEmpty());
    }

    static String settlement(long difference) {
        return difference == 0 ? "NOT_REQUIRED" : difference > 0 ? "PENDING_COLLECTION" : "PENDING_REFUND";
    }

    /** Pool-nights short of places; with locked=true the caller holds the pool locks (apply). */
    private List<String> shortages(Map<PoolNight, Integer> needed, boolean locked) {
        if (needed.isEmpty()) {
            return List.of();
        }
        Map<PoolNight, Long> poolIds = holdService.poolIds();
        List<String> out = new ArrayList<>();
        needed.forEach((pn, count) -> {
            InventoryPool pool = em.find(InventoryPool.class, poolIds.get(pn));
            if (!locked) {
                em.refresh(pool);
            }
            int available = pool.computedAvailable();
            if (available < count) {
                out.add(accommodationText(pn.type(), pn.pool(), List.of()) + " on the night of " + pn.night().format(SHORT)
                        + ": " + count + " needed, " + Math.max(available, 0) + " left");
            }
        });
        return out;
    }

    private List<Participant> activeParticipants(long bookingId) {
        return em.createQuery("select p from Participant p where p.booking.id = :b and p.participantStatus = :s "
                + "order by p.sortOrder", Participant.class)
                .setParameter("b", bookingId).setParameter("s", Participant.Status.ACTIVE).getResultList();
    }

    private Map<Long, List<ParticipantAccommodationNight>> liveNights(Set<Long> participantIds) {
        if (participantIds.isEmpty()) {
            return Map.of();
        }
        return em.createQuery("select n from ParticipantAccommodationNight n where n.participantId in :ids "
                + "and n.status = :s order by n.nightDate", ParticipantAccommodationNight.class)
                .setParameter("ids", participantIds).setParameter("s", ParticipantAccommodationNight.Status.CONFIRMED)
                .getResultList().stream()
                .collect(Collectors.groupingBy(ParticipantAccommodationNight::getParticipantId, LinkedHashMap::new,
                        Collectors.toList()));
    }

    private Map<Long, Alloc> activeAllocations(Set<Long> participantIds) {
        if (participantIds.isEmpty()) {
            return Map.of();
        }
        String in = String.join(",", Collections.nCopies(participantIds.size(), "?"));
        Map<Long, Alloc> out = new HashMap<>();
        jdbc.query("SELECT a.accommodation_night_id, a.id, a.room_id, r.room_code FROM room_allocation a "
                + "JOIN room r ON r.id = a.room_id WHERE a.status = 'ACTIVE' AND a.participant_id IN (" + in + ")", rs -> {
            out.put(rs.getLong(1), new Alloc(rs.getLong(2), rs.getLong(3), rs.getString(4)));
        }, participantIds.toArray());
        return out;
    }

    private Map<Long, Set<LocalDate>> attendance(Set<Long> participantIds) {
        if (participantIds.isEmpty()) {
            return Map.of();
        }
        String in = String.join(",", Collections.nCopies(participantIds.size(), "?"));
        Map<Long, Set<LocalDate>> out = new HashMap<>();
        jdbc.query("SELECT participant_id, camp_date FROM participant_attendance WHERE participant_id IN (" + in + ")", rs -> {
            out.computeIfAbsent(rs.getLong(1), k -> new TreeSet<>()).add(rs.getObject(2, LocalDate.class));
        }, participantIds.toArray());
        return out;
    }

    private static Long requirePool(Map<PoolNight, Long> poolIds, PoolNight pn) {
        Long id = poolIds.get(pn);
        if (id == null) {
            throw new BusinessException(ErrorCode.INVENTORY_UNAVAILABLE, "No inventory is set up for "
                    + accommodationText(pn.type(), pn.pool(), List.of()) + " on the night of " + pn.night().format(SHORT) + ".");
        }
        return id;
    }

    private static ParticipantRequest asRequest(ParticipantEdit e) {
        return new ParticipantRequest(e.fullName(), e.age(), e.gender(), e.churchName(), e.place(), e.attendanceDates(),
                e.accommodationType(), e.matDormitory(), e.accommodationNights(), e.accommodationPreference());
    }

    private static void diff(List<String> changes, String who, String field, String before, String after) {
        if (!Objects.equals(before, after)) {
            changes.add(who + ": " + field + " " + before + " → " + after);
        }
    }

    private static String attendingText(List<LocalDate> days) {
        return days.isEmpty() ? "no days" : String.join(", ", days.stream().map(d -> d.format(SHORT)).toList());
    }

    private static String accommodationText(AccommodationType type, AccommodationPool pool, List<LocalDate> nights) {
        if (type == null) {
            return "no accommodation";
        }
        String kind = type == AccommodationType.BED ? "Bed, family room"
                : pool == AccommodationPool.FEMALE ? "Mat, women's dormitory" : "Mat, men's dormitory";
        return nights.isEmpty() ? kind : kind + " (" + attendingText(nights) + ")";
    }

    private static String label(String code) {
        String s = code.toLowerCase(Locale.ROOT);
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private OffsetDateTime ist(LocalDateTime t) {
        return t == null ? null : t.atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toOffsetDateTime();
    }
}
