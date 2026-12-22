package com.family.camp.booking;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import com.family.camp.inventory.AccommodationType;
import com.family.camp.pricing.PricingVersion;

/**
 * Pure price calculation from the locked pricing version (docs/04): registration fee by age category, plus
 * per night gross − MGH subsidy for the chosen type. Integer paise only.
 */
public final class PriceCalculator {

    private PriceCalculator() {
    }

    public record Line(String lineType, LocalDate nightDate, AccommodationType type, long gross, long subsidy) {
        public long net() {
            return gross - subsidy;
        }
    }

    public record ParticipantPrice(ValidatedBooking.Participant participant, long registrationFee, long accommodationGross,
            long accommodationSubsidy, List<Line> lines) {
        public long accommodationNet() {
            return accommodationGross - accommodationSubsidy;
        }

        public long payable() {
            return registrationFee + accommodationNet();
        }
    }

    public record Breakdown(long pricingVersionId, List<ParticipantPrice> participants, long registrationTotal,
            long accommodationGross, long accommodationSubsidy) {
        public long payableTotal() {
            return registrationTotal + accommodationGross - accommodationSubsidy;
        }
    }

    public static Breakdown calculate(PricingVersion pricing, List<ValidatedBooking.Participant> participants) {
        if (!pricing.isLocked()) {
            throw new IllegalStateException("prices must be published (locked) before quoting");
        }
        List<ParticipantPrice> result = new ArrayList<>();
        long registration = 0;
        long gross = 0;
        long subsidy = 0;
        for (ValidatedBooking.Participant p : participants) {
            long fee = p.ageCategory() == AgeCategory.CHILD ? pricing.getChildRegistrationFeePaise()
                    : pricing.getAdultRegistrationFeePaise();
            List<Line> lines = new ArrayList<>();
            lines.add(new Line("REGISTRATION", null, null, fee, 0));
            long pGross = 0;
            long pSubsidy = 0;
            if (p.hasAccommodation()) {
                long nightGross = p.accommodationType() == AccommodationType.BED ? pricing.getBedGrossPerNightPaise()
                        : pricing.getMatGrossPerNightPaise();
                long nightSubsidy = p.accommodationType() == AccommodationType.BED
                        ? pricing.getBedSubsidyPerNightPaise() : pricing.getMatSubsidyPerNightPaise();
                for (LocalDate night : p.nights()) {
                    lines.add(new Line("ACCOMMODATION", night, p.accommodationType(), nightGross, nightSubsidy));
                    pGross += nightGross;
                    pSubsidy += nightSubsidy;
                }
            }
            result.add(new ParticipantPrice(p, fee, pGross, pSubsidy, List.copyOf(lines)));
            registration += fee;
            gross += pGross;
            subsidy += pSubsidy;
        }
        return new Breakdown(pricing.getId(), List.copyOf(result), registration, gross, subsidy);
    }
}
