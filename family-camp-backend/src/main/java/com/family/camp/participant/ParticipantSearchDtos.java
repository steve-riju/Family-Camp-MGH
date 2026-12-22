package com.family.camp.participant;

import java.time.LocalDate;
import java.util.List;

/** docs/06 §5 / docs/10 §4.3 participant search. No contact data: mobiles and emails belong to the booking. */
public final class ParticipantSearchDtos {

    private ParticipantSearchDtos() {
    }

    public record ParticipantPage(List<ParticipantRow> items, long total, int page, int size) {
    }

    /** status: the participant's own status; bookingStatus: the booking's. */
    public record ParticipantRow(
            long id,
            String fullName,
            int age,
            String ageCategory,
            String gender,
            String churchName,
            String place,
            String status,
            String bookingReference,
            String bookingStatus,
            List<LocalDate> attendanceDates,
            String accommodationType,
            String pool,
            List<Night> nights,
            boolean possibleDuplicate) {
    }

    /** room: "Building, Floor, Room" when allocated; status: CONFIRMED, PAYMENT_REVIEW or PENDING. */
    public record Night(LocalDate night, String status, String room) {
    }
}
