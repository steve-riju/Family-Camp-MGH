package com.family.camp.booking;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.family.camp.booking.PublicBookingDtos.AvailabilityView;
import com.family.camp.booking.PublicBookingDtos.BookingDetails;
import com.family.camp.booking.PublicBookingDtos.ChargeLineView;
import com.family.camp.booking.PublicBookingDtos.ParticipantQuote;
import com.family.camp.booking.PublicBookingDtos.QuoteView;
import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;
import com.family.camp.inventory.InventoryPool;
import com.family.camp.inventory.InventoryPoolRepository;
import com.family.camp.inventory.PoolKey;
import com.family.camp.pricing.PricingVersion;
import com.family.camp.pricing.PricingVersionRepository;
import com.family.camp.settings.CampDate;
import com.family.camp.settings.CampDateRepository;
import com.family.camp.settings.CampNight;
import com.family.camp.settings.CampNightRepository;
import com.family.camp.settings.CampSettingsService;

/**
 * docs/10 §3.3: calculates the current total without reserving anything. Requires registration to be
 * open (which implies a locked pricing version). Availability is indicative only.
 */
@Service
public class QuoteService {

    private final CampSettingsService settingsService;
    private final PricingVersionRepository pricingRepository;
    private final CampDateRepository campDateRepository;
    private final CampNightRepository campNightRepository;
    private final InventoryPoolRepository poolRepository;
    private final BookingRequestValidator validator;

    public QuoteService(CampSettingsService settingsService, PricingVersionRepository pricingRepository,
            CampDateRepository campDateRepository, CampNightRepository campNightRepository,
            InventoryPoolRepository poolRepository, BookingRequestValidator validator) {
        this.settingsService = settingsService;
        this.pricingRepository = pricingRepository;
        this.campDateRepository = campDateRepository;
        this.campNightRepository = campNightRepository;
        this.poolRepository = poolRepository;
        this.validator = validator;
    }

    /** Validation + pricing shared with booking creation. */
    public record Priced(ValidatedBooking booking, PricingVersion pricing, PriceCalculator.Breakdown breakdown) {
    }

    @Transactional(readOnly = true)
    public Priced price(BookingDetails req) {
        if (!settingsService.currentState().isOpen()) {
            throw new BusinessException(ErrorCode.REGISTRATION_CLOSED);
        }
        PricingVersion pricing = pricingRepository.findCurrent().filter(PricingVersion::isLocked)
                .orElseThrow(() -> new BusinessException(ErrorCode.REGISTRATION_CLOSED));
        ValidatedBooking booking = validator.validate(req, pricing.getChildMaxAge(),
                campDateRepository.findAllByOrderBySortOrderAsc().stream().map(CampDate::getCampDate).toList(),
                campNightRepository.findAllByOrderBySortOrderAsc().stream().map(CampNight::getNightDate).toList());
        return new Priced(booking, pricing, PriceCalculator.calculate(pricing, booking.participants(),
                validator.priceOptions(req)));
    }

    @Transactional(readOnly = true)
    public QuoteView quote(BookingDetails req) {
        Priced priced = price(req);
        PriceCalculator.Breakdown b = priced.breakdown();

        List<ParticipantQuote> participants = b.participants().stream().map(pp -> new ParticipantQuote(
                pp.participant().index(), pp.participant().ageCategory(), pp.registrationFee(),
                pp.participant().accommodationType(), pp.participant().nights().size(), pp.accommodationGross(),
                pp.accommodationSubsidy(), pp.accommodationSubsidyWaived(), pp.accommodationNet(), pp.payable(),
                pp.lines().stream().map(l -> new ChargeLineView(l.lineType(), l.nightDate(), l.type(), l.gross(),
                        l.subsidy(), l.subsidyWaived(), l.net())).toList())).toList();

        Map<String, Integer> requested = requestedPlaces(priced.booking());
        Map<String, InventoryPool> pools = new LinkedHashMap<>();
        poolRepository.findAllByOrderByNightDateAscAccommodationTypeAscPoolCodeAsc()
                .forEach(p -> pools.put(key(p.getNightDate(), new PoolKey(p.getAccommodationType(), p.getPoolCode())), p));
        List<AvailabilityView> availability = new ArrayList<>();
        requested.forEach((k, count) -> {
            InventoryPool p = pools.get(k);
            availability.add(new AvailabilityView(p.getNightDate(), p.getAccommodationType(), p.getPoolCode(), count,
                    p.computedAvailable() >= count));
        });
        boolean allAvailable = availability.stream().allMatch(AvailabilityView::available);

        PriceTotals t = b.totals();
        return new QuoteView("INR", t.registration(), t.accommodationGross(), t.accommodationSubsidy(),
                t.registration() + t.accommodationGross(), t.accommodationSubsidy(), t.payable(),
                participants, availability, allAvailable, "INDICATIVE_ONLY", t.subsidyOptOut(), t.subsidyWaived(),
                t.accommodationSubsidy() + t.subsidyWaived(), t.accommodationNet(), t.gift(), t.feesTotal());
    }

    /** Requested places per night/type/pool, in pool order. */
    static Map<String, Integer> requestedPlaces(ValidatedBooking booking) {
        Map<String, Integer> requested = new java.util.TreeMap<>();
        for (ValidatedBooking.Participant p : booking.participants()) {
            if (p.hasAccommodation()) {
                for (LocalDate night : p.nights()) {
                    requested.merge(key(night, new PoolKey(p.accommodationType(), p.pool())), 1, Integer::sum);
                }
            }
        }
        return requested;
    }

    static String key(LocalDate night, PoolKey k) {
        return night + "/" + k.type() + "/" + k.pool();
    }

}
