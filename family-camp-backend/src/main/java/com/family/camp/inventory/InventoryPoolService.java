package com.family.camp.inventory;

import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.family.camp.common.exception.BusinessException;
import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;
import com.family.camp.common.exception.ErrorCode;
import com.family.camp.inventory.AdminAccommodationDtos.InventorySummary;
import com.family.camp.inventory.AdminAccommodationDtos.NightSummary;
import com.family.camp.inventory.AdminAccommodationDtos.PoolChange;
import com.family.camp.inventory.AdminAccommodationDtos.PoolSummary;

/**
 * Keeps inventory_pool.total_quantity equal to the configured stock of active rooms, for every
 * night (D4), and never lets a total fall below held + paid-unallocated + allocated (D12).
 */
@Service
public class InventoryPoolService {

    private static final DateTimeFormatter NIGHT = DateTimeFormatter.ofPattern("d MMM yyyy");

    private final InventoryPoolRepository poolRepository;
    private final RoomRepository roomRepository;
    private final EntityManager entityManager;

    public InventoryPoolService(InventoryPoolRepository poolRepository, RoomRepository roomRepository,
            EntityManager entityManager) {
        this.poolRepository = poolRepository;
        this.roomRepository = roomRepository;
        this.entityManager = entityManager;
    }

    /**
     * Applies a per-pool change to every night. The caller must already hold the room row lock
     * (lock order: room → inventory_pool, pools by ascending id).
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public List<PoolChange> applyDelta(Map<PoolKey, Integer> delta) {
        if (delta.isEmpty()) {
            return List.of();
        }
        List<Long> ids = poolRepository.findPoolIdentities().stream()
                .filter(row -> delta.containsKey(new PoolKey((AccommodationType) row[1], (AccommodationPool) row[2])))
                .map(row -> (Long) row[0])
                .sorted()
                .toList();
        // SELECT ... FOR UPDATE one by one in ascending id order; refresh guarantees the counters are
        // read under the lock even if this persistence context already holds the rows.
        List<InventoryPool> locked = new ArrayList<>();
        for (Long id : ids) {
            InventoryPool p = entityManager.find(InventoryPool.class, id);
            entityManager.refresh(p, LockModeType.PESSIMISTIC_WRITE);
            locked.add(p);
        }
        long nights = locked.stream().map(InventoryPool::getNightDate).distinct().count();
        if (nights == 0 || locked.size() != nights * delta.size()) {
            throw new IllegalStateException("inventory_pool rows missing for " + delta.keySet());
        }
        List<String> violations = new ArrayList<>();
        for (InventoryPool p : locked) {
            int change = delta.get(new PoolKey(p.getAccommodationType(), p.getPoolCode()));
            int next = p.getTotalQuantity() + change;
            if (next < p.committedQuantity()) {
                violations.add(String.format("%s %s/%s: total would be %d but %d are held, paid or allocated",
                        NIGHT.format(p.getNightDate()), p.getAccommodationType(), p.getPoolCode(), next, p.committedQuantity()));
            }
        }
        if (!violations.isEmpty()) {
            throw new BusinessException(ErrorCode.INVENTORY_BELOW_COMMITMENTS,
                    ErrorCode.INVENTORY_BELOW_COMMITMENTS.defaultMessage() + " " + String.join("; ", violations) + ".");
        }
        List<PoolChange> changes = new ArrayList<>();
        for (InventoryPool p : locked) {
            int before = p.getTotalQuantity();
            p.adjustTotal(delta.get(new PoolKey(p.getAccommodationType(), p.getPoolCode())));
            changes.add(new PoolChange(p.getNightDate(), p.getAccommodationType(), p.getPoolCode(), before, p.getTotalQuantity()));
        }
        poolRepository.flush();
        changes.sort(Comparator.comparing(PoolChange::nightDate).thenComparing(PoolChange::type).thenComparing(PoolChange::pool));
        return changes;
    }

    /** docs/06 §7: per night and type — total, held, paid-unallocated, allocated, available. */
    @Transactional(readOnly = true)
    public InventorySummary summary() {
        Map<PoolKey, Integer> configured = configuredStock();
        Map<java.time.LocalDate, List<PoolSummary>> byNight = new LinkedHashMap<>();
        boolean allConsistent = true;
        for (InventoryPool p : poolRepository.findAllByOrderByNightDateAscAccommodationTypeAscPoolCodeAsc()) {
            int cfg = configured.getOrDefault(new PoolKey(p.getAccommodationType(), p.getPoolCode()), 0);
            boolean consistent = cfg == p.getTotalQuantity();
            allConsistent &= consistent;
            byNight.computeIfAbsent(p.getNightDate(), n -> new ArrayList<>()).add(new PoolSummary(
                    p.getAccommodationType(), p.getPoolCode(), p.getTotalQuantity(), p.getHeldQuantity(),
                    p.getPaidUnallocatedQuantity(), p.getAllocatedQuantity(), p.computedAvailable(), cfg, consistent));
        }
        List<NightSummary> nights = byNight.entrySet().stream()
                .map(e -> new NightSummary(e.getKey(), List.copyOf(e.getValue()))).toList();
        return new InventorySummary(nights, allConsistent);
    }

    private Map<PoolKey, Integer> configuredStock() {
        Map<PoolKey, Integer> result = new HashMap<>();
        for (Object[] row : roomRepository.sumActiveStockByPolicy()) {
            AccommodationPool policy = (AccommodationPool) row[0];
            int beds = ((Number) Objects.requireNonNullElse(row[1], 0)).intValue();
            int mats = ((Number) Objects.requireNonNullElse(row[2], 0)).intValue();
            PoolKey.roomContribution(policy, beds, mats, true).forEach((k, v) -> result.merge(k, v, Integer::sum));
        }
        return result;
    }

}
