package com.family.camp.booking;

/**
 * Booking-level money of one price revision, in paise (V13). The payable total is always derived here:
 * registration + accommodation gross − applied MGH subsidy + voluntary gift.
 *
 * @param subsidyOptOut  the booking chose to pay the full accommodation amount (one choice per booking)
 * @param subsidyWaived  subsidy that would have applied but was waived by that choice (0 unless opted out)
 * @param gift           voluntary gift offering towards camp expenses (0 = none); never a participant charge
 */
public record PriceTotals(long registration, long accommodationGross, long accommodationSubsidy, boolean subsidyOptOut,
        long subsidyWaived, long gift) {

    public PriceTotals {
        if (registration < 0 || accommodationGross < 0 || accommodationSubsidy < 0 || subsidyWaived < 0 || gift < 0
                || accommodationSubsidy > accommodationGross || subsidyWaived > accommodationGross
                || (subsidyOptOut && accommodationSubsidy != 0) || (!subsidyOptOut && subsidyWaived != 0)) {
            throw new IllegalArgumentException("inconsistent price totals");
        }
    }

    public long accommodationNet() {
        return accommodationGross - accommodationSubsidy;
    }

    /** Registration + accommodation after subsidy, without the gift. */
    public long feesTotal() {
        return registration + accommodationNet();
    }

    public long payable() {
        return feesTotal() + gift;
    }
}
