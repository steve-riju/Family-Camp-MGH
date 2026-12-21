package com.family.camp.allocation;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface RoomAllocationRepository extends JpaRepository<RoomAllocation, Long> {

    boolean existsByRoomIdAndStatus(Long roomId, RoomAllocation.Status status);

    /** Highest number of active allocations in this room on any single night. */
    @Query("select coalesce(max(c), 0) from (select count(a) as c from RoomAllocation a"
            + " where a.roomId = :roomId and a.status = com.family.camp.allocation.RoomAllocation.Status.ACTIVE"
            + " group by a.nightDate)")
    int maxActivePerNight(@Param("roomId") Long roomId);
}
