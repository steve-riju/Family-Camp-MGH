package com.family.camp.booking;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import com.family.camp.inventory.AccommodationType;
import com.family.camp.pricing.PricingVersion;

/**
 * Pure price calculation from the locked pricing version (docs/04): registration fee by age category, plus per night
 * gross − MGH subsidy for the chosen type, plus the booking's voluntary gift. Integer paise only.
 *
 * <p>V13: with {@code subsidyOptOut} the booking pays the full gross accommodation rate; each night's subsidy is then
 * 0 and the subsidy that would have applied is reported as waived. Registration fees never carry a subsidy, so the
 * choice never changes them, and a booking without accommodation is priced exactly as before.</p>
 */
public final class PriceCalculator {

    private PriceCalculator() {
    }

    /** Booking-level choices that affect the price (V13). Defaults: subsidised, no gift. */
    public record Options(boolean subsidyOptOut, long giftPaise) {
        public static final Options DEFAULT = new Options(false, 0);

        public Options {
            if (giftPaise < 0) {
                throw new IllegalArgumentException("gift must not be negative");
            }
        }
    }

    public record Line(String lineType, LocalDate nightDate, AccommodationType type, long gross, long subsidy,
            long subsidyWaived) {
        public long net() {
            return gross - subsidy;
        }
    }

    public record ParticipantPrice(ValidatedBooking.Participant participant, long registrationFee, long accommodationGross,
            long accommodationSubsidy, long accommodationSubsidyWaived, List<Line> lines) {
        public long accommodationNet() {
            return accommodationGross - accommodationSubsidy;
        }

        public long payable() {
            return registrationFee + accommodationNet();
        }
    }

    public record Breakdown(long pricingVersionId, List<ParticipantPrice> participants, long registrationTotal,
            long accommodationGross, long accommodationSubsidy, boolean subsidyOptOut, long subsidyWaived, long gift) {

        public PriceTotals totals() {
            return new PriceTotals(registrationTotal, accommodationGross, accommodationSubsidy, subsidyOptOut,
                    subsidyWaived, gift);
        }

        public long payableTotal() {
            return totals().payable();
        }
    }

    public static Breakdown calculate(PricingVersion pricing, List<ValidatedBooking.Participant> participants) {
        return calculate(pricing, participants, Options.DEFAULT);
    }

    public static Breakdown calculate(PricingVersion pricing, List<ValidatedBooking.Participant> participants,
            Options options) {
        if (!pricing.isLocked()) {
            throw new IllegalStateException("prices must be published (locked) before quoting");
        }
        // The choice only means something with accommodation: without any, the booking stays "subsidised" (nothing
        // to waive), so no flag is stored that could be mistaken for a contribution.
        boolean optOut = options.subsidyOptOut() && participants.stream().anyMatch(ValidatedBooking.Participant::hasAccommodation);
        List<ParticipantPrice> result = new ArrayList<>();
        long registration = 0;
        long gross = 0;
        long subsidy = 0;
        long waived = 0;
        for (ValidatedBooking.Participant p : participants) {
            long fee = p.ageCategory() == AgeCategory.CHILD ? pricing.getChildRegistrationFeePaise()
                    : pricing.getAdultRegistrationFeePaise();
            List<Line> lines = new ArrayList<>();
            lines.add(new Line("REGISTRATION", null, null, fee, 0, 0));
            long pGross = 0;
            long pSubsidy = 0;
            long pWaived = 0;
            if (p.hasAccommodation()) {
                long nightGross = p.accommodationType() == AccommodationType.BED ? pricing.getBedGrossPerNightPaise()
                        : pricing.getMatGrossPerNightPaise();
                long nightSubsidy = p.accommodationType() == AccommodationType.BED
                        ? pricing.getBedSubsidyPerNightPaise() : pricing.getMatSubsidyPerNightPaise();
                long applied = optOut ? 0 : nightSubsidy;
                long notTaken = optOut ? nightSubsidy : 0;
                for (LocalDate night : p.nights()) {
                    lines.add(new Line("ACCOMMODATION", night, p.accommodationType(), nightGross, applied, notTaken));
                    pGross += nightGross;
                    pSubsidy += applied;
                    pWaived += notTaken;
                }
            }
            result.add(new ParticipantPrice(p, fee, pGross, pSubsidy, pWaived, List.copyOf(lines)));
            registration += fee;
            gross += pGross;
            subsidy += pSubsidy;
            waived += pWaived;
        }
        return new Breakdown(pricing.getId(), List.copyOf(result), registration, gross, subsidy, optOut, waived,
                options.giftPaise());
    }
}
