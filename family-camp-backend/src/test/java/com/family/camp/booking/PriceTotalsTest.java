package com.family.camp.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

/** V13 money invariants, mirrored by the ck_*_payable / ck_*_waiver / ck_*_gift CHECK constraints. */
class PriceTotalsTest {

    @Test
    void derivesNetFeesAndPayable() {
        PriceTotals subsidised = new PriceTotals(30000, 70000, 40000, false, 0, 0);
        assertThat(subsidised.accommodationNet()).isEqualTo(30000);
        assertThat(subsidised.payable()).isEqualTo(60000);

        PriceTotals full = new PriceTotals(30000, 70000, 0, true, 40000, 25050);
        assertThat(full.accommodationNet()).isEqualTo(70000);
        assertThat(full.feesTotal()).isEqualTo(100000);
        assertThat(full.payable()).isEqualTo(125050);
    }

    @Test
    void rejectsInconsistentTotals() {
        assertThatThrownBy(() -> new PriceTotals(0, 0, 0, false, 0, -1)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PriceTotals(0, 100, 50, true, 50, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PriceTotals(0, 100, 0, false, 50, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PriceTotals(0, 100, 0, true, 150, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new PriceTotals(0, 100, 150, false, 0, 0)).isInstanceOf(IllegalArgumentException.class);
    }
}
