package com.family.camp.inventory;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

public interface RoomRepository extends JpaRepository<Room, Long> {

    List<Room> findByFloorIdOrderByRoomCodeAsc(Long floorId);

    List<Room> findAllByOrderByRoomCodeAsc();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select r from Room r where r.id = :id")
    Optional<Room> findByIdForUpdate(@Param("id") Long id);

    boolean existsByFloorIdAndRoomCodeIgnoreCase(Long floorId, String roomCode);

    boolean existsByFloorIdAndRoomCodeIgnoreCaseAndIdNot(Long floorId, String roomCode, Long id);

    long countByFloorIdAndActiveTrue(Long floorId);

    @Query("select count(r) from Room r where r.floor.building.id = :buildingId and r.active = true")
    long countActiveInBuilding(@Param("buildingId") Long buildingId);

    @Query("select count(r) from Room r where r.floor.id = :floorId and r.active = true")
    long countActiveOnFloor(@Param("floorId") Long floorId);

    /** Configured stock of all active rooms per policy, for reconciliation against pool totals. */
    @Query("select r.genderPolicy, sum(r.bedStock), sum(r.matStock) from Room r where r.active = true group by r.genderPolicy")
    List<Object[]> sumActiveStockByPolicy();
    /** Parent id without loading the entity, so the later locked read is the first (fresh) load. */
    @Query("select r.floor.id from Room r where r.id = :id")
    Optional<Long> findFloorIdById(@Param("id") Long id);
}
