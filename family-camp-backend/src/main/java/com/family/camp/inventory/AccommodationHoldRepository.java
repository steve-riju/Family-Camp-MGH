package com.family.camp.inventory;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface AccommodationHoldRepository extends JpaRepository<AccommodationHold, Long> {

    /** Expiry sweep (docs/17 §7.3): plain read, no locks. */
    @Query("""
            select h.id from AccommodationHold h
             where h.status = com.family.camp.inventory.AccommodationHold.Status.ACTIVE and h.expiresAt < :now
             order by h.expiresAt""")
    List<Long> findLapsedIds(Instant now, Pageable page);

    /** Checkout pre-step (docs/17 §7.4): lapsed holds blocking the requested pools. */
    @Query("""
            select distinct h.id from AccommodationHold h, AccommodationHoldItem i
             where i.holdId = h.id and h.status = com.family.camp.inventory.AccommodationHold.Status.ACTIVE
               and h.expiresAt < :now and i.inventoryPoolId in :poolIds""")
    List<Long> findLapsedIdsBlocking(Instant now, Collection<Long> poolIds);

    @Query("""
            select h.id from AccommodationHold h
             where h.bookingId = :bookingId and h.status = com.family.camp.inventory.AccommodationHold.Status.ACTIVE""")
    Optional<Long> findActiveIdByBooking(Long bookingId);

    @Query("select h.bookingId from AccommodationHold h where h.id = :holdId")
    Optional<Long> findBookingId(Long holdId);
}
