package com.family.camp.inventory;

import java.util.HashMap;
import java.util.Map;

/**
 * Inventory pool identity per night (approved model: beds only in family rooms → BED/FAMILY;
 * men's/women's dorms are mats only → MAT/MALE, MAT/FEMALE).
 */
public record PoolKey(AccommodationType type, AccommodationPool pool) {

    /**
     * Places one room adds to each pool on every night (D4: stock is configured once and applies to
     * each night independently). Inactive rooms contribute nothing.
     */
    public static Map<PoolKey, Integer> roomContribution(AccommodationPool policy, int bedStock, int matStock,
            boolean active) {
        Map<PoolKey, Integer> result = new HashMap<>();
        if (!active) {
            return result;
        }
        if (bedStock > 0) {
            result.merge(new PoolKey(AccommodationType.BED, AccommodationPool.FAMILY), bedStock, Integer::sum);
        }
        if (matStock > 0) {
            result.merge(new PoolKey(AccommodationType.MAT, policy), matStock, Integer::sum);
        }
        return result;
    }

    /** new − old per pool; keys with zero change are omitted. */
    public static Map<PoolKey, Integer> delta(Map<PoolKey, Integer> before, Map<PoolKey, Integer> after) {
        Map<PoolKey, Integer> delta = new HashMap<>(after);
        before.forEach((k, v) -> delta.merge(k, -v, Integer::sum));
        delta.values().removeIf(v -> v == 0);
        return delta;
    }
}
