package com.family.camp.booking;

import java.time.LocalDate;
import java.util.List;

import com.family.camp.inventory.AccommodationPool;
import com.family.camp.inventory.AccommodationType;

/** A booking request after server-side validation and normalisation. */
public record ValidatedBooking(
        String primaryMobile,
        String additionalMobile,
        String email,
        String preferredLanguage,
        List<Participant> participants) {

    public record Participant(
            int index,
            String fullName,
            int age,
            AgeCategory ageCategory,
            Gender gender,
            String churchName,
            String place,
            List<LocalDate> attendanceDates,
            AccommodationType accommodationType,
            Gender matDormitory,
            /** BED → FAMILY; MAT → the chosen dormitory. Null without accommodation. */
            AccommodationPool pool,
            List<LocalDate> nights,
            String accommodationPreference) {

        public boolean hasAccommodation() {
            return accommodationType != null;
        }
    }
}
