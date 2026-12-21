package com.family.camp.inventory;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import org.junit.jupiter.api.Test;

import com.family.camp.common.exception.BusinessException;

class PoolKeyTest {

    static final PoolKey BED_FAMILY = new PoolKey(AccommodationType.BED, AccommodationPool.FAMILY);
    static final PoolKey MAT_MALE = new PoolKey(AccommodationType.MAT, AccommodationPool.MALE);
    static final PoolKey MAT_FEMALE = new PoolKey(AccommodationType.MAT, AccommodationPool.FEMALE);

    @Test
    void roomsMapToTheirPool() {
        assertThat(PoolKey.roomContribution(AccommodationPool.FAMILY, 4, 0, true)).containsExactly(Map.entry(BED_FAMILY, 4));
        assertThat(PoolKey.roomContribution(AccommodationPool.MALE, 0, 10, true)).containsExactly(Map.entry(MAT_MALE, 10));
        assertThat(PoolKey.roomContribution(AccommodationPool.FEMALE, 0, 7, true)).containsExactly(Map.entry(MAT_FEMALE, 7));
        assertThat(PoolKey.roomContribution(AccommodationPool.MALE, 0, 10, false)).isEmpty();
    }

    @Test
    void deltaCoversStockPolicyAndActiveChanges() {
        assertThat(PoolKey.delta(PoolKey.roomContribution(AccommodationPool.MALE, 0, 10, true),
                PoolKey.roomContribution(AccommodationPool.MALE, 0, 6, true))).containsExactly(Map.entry(MAT_MALE, -4));
        assertThat(PoolKey.delta(PoolKey.roomContribution(AccommodationPool.MALE, 0, 10, true),
                PoolKey.roomContribution(AccommodationPool.FEMALE, 0, 10, true)))
            .containsOnly(Map.entry(MAT_MALE, -10), Map.entry(MAT_FEMALE, 10));
        assertThat(PoolKey.delta(PoolKey.roomContribution(AccommodationPool.FAMILY, 3, 0, false),
                PoolKey.roomContribution(AccommodationPool.FAMILY, 3, 0, true))).containsExactly(Map.entry(BED_FAMILY, 3));
        assertThat(PoolKey.delta(PoolKey.roomContribution(AccommodationPool.FAMILY, 3, 0, true),
                PoolKey.roomContribution(AccommodationPool.FAMILY, 3, 0, true))).isEmpty();
    }

    @Test
    void roomValidation() {
        AccommodationService.validateRoom(AccommodationPool.FAMILY, 4, 4, 0);
        AccommodationService.validateRoom(AccommodationPool.MALE, 0, 0, 0);
        assertThatThrownBy(() -> AccommodationService.validateRoom(AccommodationPool.MALE, 10, 1, 5))
            .isInstanceOf(BusinessException.class)
            .satisfies(e -> assertThat(((BusinessException) e).getFieldErrors()).containsKey("bedStock"));
        assertThatThrownBy(() -> AccommodationService.validateRoom(AccommodationPool.FAMILY, 10, 2, 1))
            .satisfies(e -> assertThat(((BusinessException) e).getFieldErrors()).containsKey("matStock"));
        assertThatThrownBy(() -> AccommodationService.validateRoom(AccommodationPool.FEMALE, 4, 0, 5))
            .satisfies(e -> assertThat(((BusinessException) e).getFieldErrors()).containsKey("physicalCapacity"));
    }
}
