package com.family.camp.inventory;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.family.camp.booking.ParticipantAccommodationNight;
import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;
import com.family.camp.common.persistence.RowLocks;
import com.family.camp.config.AppProperties;

import jakarta.persistence.EntityManager;

/**
 * Five-minute accommodation holds (A15, docs/17 §7.2–7.4). A hold is not a registration (A8): expiry releases
 * its places exactly once and leaves the booking PENDING_PAYMENT with its night rows PENDING.
 */
@Service
public class HoldService {

    private static final Logger log = LoggerFactory.getLogger(HoldService.class);
    private static final DateTimeFormatter NIGHT = DateTimeFormatter.ofPattern("d MMM yyyy");

    private final AccommodationHoldRepository holds;
    private final AccommodationHoldItemRepository items;
    private final InventoryPoolRepository pools;
    private final RowLocks locks;
    private final EntityManager em;
    private final Clock clock;
    private final Duration holdDuration;
    private final TransactionTemplate tx;

    public HoldService(AccommodationHoldRepository holds, AccommodationHoldItemRepository items,
            InventoryPoolRepository pools, RowLocks locks, EntityManager em, Clock clock, AppProperties props,
            PlatformTransactionManager txManager) {
        this.holds = holds;
        this.items = items;
        this.pools = pools;
        this.locks = locks;
        this.em = em;
        this.clock = clock;
        this.holdDuration = props.booking().holdDuration();
        this.tx = new TransactionTemplate(txManager);
    }

    /** Pool row id per (night, type, pool). */
    public Map<PoolNight, Long> poolIds() {
        Map<PoolNight, Long> ids = new HashMap<>();
        for (Object[] row : pools.findPoolKeys()) {
            ids.put(new PoolNight((LocalDate) row[1], (AccommodationType) row[2], (AccommodationPool) row[3]), (Long) row[0]);
        }
        return ids;
    }

    public record PoolNight(LocalDate night, AccommodationType type, AccommodationPool pool) {
        public static PoolNight of(ParticipantAccommodationNight n) {
            return new PoolNight(n.getNightDate(), n.getAccommodationType(), n.getPoolCode());
        }
    }

    /**
     * Creates an ACTIVE hold for the given PENDING night rows (docs/17 §7.4 steps 4–8). The caller holds the
     * booking lock (or inserted the booking in this transaction). Throws INVENTORY_UNAVAILABLE, naming each
     * short night/type/pool in fieldErrors, if any pool lacks places; the transaction then rolls back.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public AccommodationHold createHold(Long bookingId, List<ParticipantAccommodationNight> nights) {
        Instant now = clock.instant();
        AccommodationHold hold = new AccommodationHold(bookingId, now, now.plus(holdDuration));
        em.persist(hold);
        Map<PoolNight, Long> poolIds = poolIds();
        Map<Long, Integer> needed = new LinkedHashMap<>();
        for (ParticipantAccommodationNight n : nights) {
            needed.merge(requirePool(poolIds, PoolNight.of(n)), 1, Integer::sum);
        }
        List<InventoryPool> locked = locks.lockAll(InventoryPool.class, needed.keySet());
        Map<String, String> shortages = new LinkedHashMap<>();
        for (InventoryPool p : locked) {
            if (p.computedAvailable() < needed.get(p.getId())) {
                shortages.put("accommodation[" + p.getNightDate() + "/" + p.getAccommodationType() + "/" + p.getPoolCode() + "]",
                        "UNAVAILABLE");
            }
        }
        if (!shortages.isEmpty()) {
            throw new BusinessException(ErrorCode.INVENTORY_UNAVAILABLE, ErrorCode.INVENTORY_UNAVAILABLE.defaultMessage()
                    + " " + describe(shortages.keySet()) + " You can register without accommodation instead.", shortages);
        }
        locked.forEach(p -> p.hold(needed.get(p.getId())));
        em.flush();
        for (ParticipantAccommodationNight n : nights) {
            em.persist(new AccommodationHoldItem(hold.getId(), n.getId(), n.getNightDate(), n.getAccommodationType(),
                    n.getPoolCode(), poolIds.get(PoolNight.of(n))));
        }
        em.flush();
        return hold;
    }

    /**
     * Closes an ACTIVE hold and returns its places to available. Caller holds booking → hold locks; pools are
     * locked here (ascending id).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void release(AccommodationHold hold, AccommodationHold.Status status, AccommodationHold.CloseReason reason) {
        Map<Long, Integer> perPool = countPerPool(hold.getId());
        List<InventoryPool> locked = locks.lockAll(InventoryPool.class, perPool.keySet());
        hold.close(status, reason, clock.instant());
        locked.forEach(p -> p.releaseHold(perPool.get(p.getId())));
        em.flush();
    }

    /** Paid: held → paid-unallocated. Caller holds booking → order → transaction → hold locks. */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<AccommodationHoldItem> convert(AccommodationHold hold) {
        Map<Long, Integer> perPool = countPerPool(hold.getId());
        List<InventoryPool> locked = locks.lockAll(InventoryPool.class, perPool.keySet());
        hold.close(AccommodationHold.Status.CONVERTED, AccommodationHold.CloseReason.PAID, clock.instant());
        locked.forEach(p -> p.convertHeld(perPool.get(p.getId())));
        em.flush();
        return items.findByHoldIdOrderById(hold.getId());
    }

    /**
     * Late payment without an active hold (A9b, all-or-nothing): reserves every night from available, or
     * nothing. Caller holds the booking lock. Returns false if any pool is short.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean reservePaid(List<ParticipantAccommodationNight> nights) {
        Map<PoolNight, Long> poolIds = poolIds();
        Map<Long, Integer> needed = new LinkedHashMap<>();
        nights.forEach(n -> needed.merge(requirePool(poolIds, PoolNight.of(n)), 1, Integer::sum));
        List<InventoryPool> locked = locks.lockAll(InventoryPool.class, needed.keySet());
        if (locked.stream().anyMatch(p -> p.computedAvailable() < needed.get(p.getId()))) {
            return false;
        }
        locked.forEach(p -> p.reservePaid(needed.get(p.getId())));
        em.flush();
        return true;
    }

    /**
     * docs/17 §7.2: one short transaction per hold. Skips a busy booking (SKIP LOCKED) and holds that are no
     * longer ACTIVE or not yet past expiry. Returns true if this call released the hold.
     */
    public boolean expireHold(Long holdId) {
        Long bookingId = holds.findBookingId(holdId).orElse(null);
        if (bookingId == null) {
            return false;
        }
        Boolean released = tx.execute(status -> {
            if (!locks.tryLockBooking(bookingId)) {
                return false;
            }
            AccommodationHold hold = locks.lock(AccommodationHold.class, holdId);
            if (!hold.isActive() || !hold.getExpiresAt().isBefore(clock.instant())) {
                return false;
            }
            release(hold, AccommodationHold.Status.EXPIRED, AccommodationHold.CloseReason.TIMEOUT);
            return true;
        });
        return Boolean.TRUE.equals(released);
    }

    /** Checkout pre-step (docs/17 §7.4): frees places held by abandoned checkouts in the requested pools. */
    public void expireLapsedBlocking(Collection<Long> poolIds) {
        if (!poolIds.isEmpty()) {
            holds.findLapsedIdsBlocking(clock.instant(), poolIds).forEach(this::expireSafely);
        }
    }

    /** docs/17 §7.3: every 15 seconds, up to 100 lapsed holds per sweep. */
    @Scheduled(fixedDelay = 15_000, initialDelay = 15_000)
    public int sweepExpiredHolds() {
        List<Long> lapsed = holds.findLapsedIds(clock.instant(), PageRequest.of(0, 100));
        int released = 0;
        for (Long id : lapsed) {
            released += expireSafely(id) ? 1 : 0;
        }
        return released;
    }

    private boolean expireSafely(Long holdId) {
        try {
            return expireHold(holdId);
        } catch (RuntimeException e) {
            // L7: retried on the next sweep
            log.warn("Hold {} expiry deferred: {}", holdId, e.getClass().getSimpleName());
            return false;
        }
    }

    private Map<Long, Integer> countPerPool(Long holdId) {
        return items.findByHoldIdOrderById(holdId).stream()
                .collect(Collectors.toMap(AccommodationHoldItem::getInventoryPoolId, i -> 1, Integer::sum));
    }

    private static Long requirePool(Map<PoolNight, Long> poolIds, PoolNight key) {
        Long id = poolIds.get(key);
        if (id == null) {
            throw new IllegalStateException("inventory_pool row missing for " + key);
        }
        return id;
    }

    private static String describe(Collection<String> keys) {
        return keys.stream().map(k -> {
            String[] parts = k.substring(k.indexOf('[') + 1, k.length() - 1).split("/");
            return NIGHT.format(LocalDate.parse(parts[0])) + " " + parts[1] + " (" + parts[2] + ")";
        }).collect(Collectors.joining(", ", "Unavailable: ", "."));
    }
}
