package com.family.camp.booking;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ParticipantAccommodationNightRepository extends JpaRepository<ParticipantAccommodationNight, Long> {

    @Query("""
            select n from ParticipantAccommodationNight n
             where n.status = :status
               and n.participantId in (select p.id from Participant p where p.booking.id = :bookingId)
             order by n.id""")
    List<ParticipantAccommodationNight> findByBookingAndStatus(Long bookingId, ParticipantAccommodationNight.Status status);
}
