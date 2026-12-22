package com.family.camp.booking;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface BookingRepository extends JpaRepository<Booking, Long> {

    boolean existsByPublicReference(String publicReference);

    @Query("select b.id from Booking b where b.publicReference = :reference")
    Optional<Long> findIdByReference(String reference);
}
