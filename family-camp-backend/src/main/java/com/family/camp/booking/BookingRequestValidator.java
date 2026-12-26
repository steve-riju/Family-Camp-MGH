package com.family.camp.booking;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.springframework.stereotype.Component;

import com.family.camp.booking.PublicBookingDtos.BookingDetails;
import com.family.camp.booking.PublicBookingDtos.ParticipantRequest;
import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;
import com.family.camp.common.validation.IndianMobile;
import com.family.camp.config.AppProperties;
import com.family.camp.inventory.AccommodationPool;
import com.family.camp.inventory.AccommodationType;

/**
 * Cross-field rules the annotations cannot express (docs/10 §3.3, approved decisions 4, 18, 19, 28, A13).
 * Field errors are keyed like {@code participants[1].matDormitory} to match bean-validation paths.
 */
@Component
public class BookingRequestValidator {

    private final int maxParticipants;
    private final long giftMaxPaise;

    public BookingRequestValidator(AppProperties props) {
        this.maxParticipants = props.booking().maxParticipants();
        this.giftMaxPaise = props.booking().giftMaxPaise();
    }

    /**
     * V13: the booking's subsidy choice and gift, after validation. The gift must be whole paise (decimals are already
     * refused by JSON binding), not negative, and within the technical ceiling app.booking.gift-max-paise (a guard
     * against typing mistakes and overflow, not a business limit).
     */
    public PriceCalculator.Options priceOptions(BookingDetails req) {
        Long gift = req.giftPaise();
        if (gift != null && (gift < 0 || gift > giftMaxPaise)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, ErrorCode.VALIDATION_ERROR.defaultMessage(),
                    Map.of("giftPaise", gift < 0 ? "must not be negative" : "is larger than the portal can accept"));
        }
        return req.priceOptions();
    }

    public ValidatedBooking validate(BookingDetails req, int childMaxAge, List<LocalDate> campDates,
            List<LocalDate> campNights) {
        Map<String, String> errors = new LinkedHashMap<>();

        String primary = IndianMobile.normalize(req.primaryMobile()).orElse(null);
        if (primary == null) {
            errors.put("primaryMobile", "enter a valid 10-digit Indian mobile number");
        } else if (!primary.equals(IndianMobile.normalize(req.confirmMobile()).orElse(null))) {
            errors.put("confirmMobile", "MOBILE_MISMATCH");
        }
        String additional = null;
        if (req.additionalMobile() != null && !req.additionalMobile().isBlank()) {
            additional = IndianMobile.normalize(req.additionalMobile()).orElse(null);
            if (additional == null) {
                errors.put("additionalMobile", "enter a valid 10-digit Indian mobile number");
            }
        }
        String language = req.preferredLanguage() == null || req.preferredLanguage().isBlank() ? "en" : req.preferredLanguage();
        if (!language.equals("en") && !language.equals("ta")) {
            errors.put("preferredLanguage", "must be en or ta");
        }
        if (req.participants().size() > maxParticipants) {
            errors.put("participants", "at most " + maxParticipants + " participants per booking");
        }

        List<ValidatedBooking.Participant> participants = new ArrayList<>();
        for (int i = 0; i < req.participants().size(); i++) {
            participants.add(validateParticipant(i, req.participants().get(i), childMaxAge, campDates, campNights, errors));
        }

        if (!errors.isEmpty()) {
            boolean onlyMobileMismatch = errors.size() == 1 && "MOBILE_MISMATCH".equals(errors.get("confirmMobile"));
            if (onlyMobileMismatch) {
                throw new BusinessException(ErrorCode.MOBILE_MISMATCH, null,
                        Map.of("confirmMobile", ErrorCode.MOBILE_MISMATCH.defaultMessage()));
            }
            errors.replaceAll((k, v) -> "MOBILE_MISMATCH".equals(v) ? ErrorCode.MOBILE_MISMATCH.defaultMessage() : v);
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, null, errors);
        }
        String email = req.email() == null || req.email().isBlank() ? null : req.email().trim();
        return new ValidatedBooking(primary, additional, email, language, List.copyOf(participants));
    }

    private ValidatedBooking.Participant validateParticipant(int i, ParticipantRequest p, int childMaxAge,
            List<LocalDate> campDates, List<LocalDate> campNights, Map<String, String> errors) {
        String path = "participants[" + i + "].";
        AgeCategory category = p.age() <= childMaxAge ? AgeCategory.CHILD : AgeCategory.ADULT;

        List<LocalDate> attendance = distinctSorted(p.attendanceDates(), path + "attendanceDates", errors);
        if (!campDates.containsAll(attendance)) {
            errors.put(path + "attendanceDates", "must be camp dates only");
        }

        List<LocalDate> nights = p.accommodationNights() == null ? List.of()
                : distinctSorted(p.accommodationNights(), path + "accommodationNights", errors);
        AccommodationPool pool = null;
        if (p.accommodationType() == null) {
            if (!nights.isEmpty()) {
                errors.put(path + "accommodationNights", "choose an accommodation type or remove the nights");
            }
            if (p.matDormitory() != null) {
                errors.put(path + "matDormitory", "only applies to floor mats");
            }
        } else {
            if (nights.isEmpty()) {
                errors.put(path + "accommodationNights", "select at least one night");
            } else if (!campNights.containsAll(nights)) {
                errors.put(path + "accommodationNights", "must be accommodation nights only");
            }
            if (p.accommodationType() == AccommodationType.BED) {
                pool = AccommodationPool.FAMILY;
                if (p.matDormitory() != null) {
                    errors.put(path + "matDormitory", "only applies to floor mats");
                }
            } else {
                if (p.matDormitory() == null) {
                    errors.put(path + "matDormitory", "choose the men's or women's dormitory");
                } else if (category == AgeCategory.ADULT && p.matDormitory() != p.gender()) {
                    // A3: adults use their own gender's dormitory; children may choose either.
                    errors.put(path + "matDormitory", "adults must use their own gender's dormitory");
                } else {
                    pool = p.matDormitory() == Gender.MALE ? AccommodationPool.MALE : AccommodationPool.FEMALE;
                }
            }
        }
        return new ValidatedBooking.Participant(i, p.fullName().trim(), p.age(), category, p.gender(),
                p.churchName().trim(), p.place().trim(), attendance, p.accommodationType(),
                p.accommodationType() == AccommodationType.MAT ? p.matDormitory() : null, pool, nights,
                p.accommodationPreference() == null || p.accommodationPreference().isBlank() ? null
                        : p.accommodationPreference().trim());
    }

    private static List<LocalDate> distinctSorted(List<LocalDate> dates, String field, Map<String, String> errors) {
        Set<LocalDate> seen = new HashSet<>();
        for (LocalDate d : dates) {
            if (!seen.add(d)) {
                errors.put(field, "contains a duplicate date");
            }
        }
        return seen.stream().sorted().toList();
    }
}
