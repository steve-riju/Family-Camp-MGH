package com.family.camp.inventory;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

public interface FloorRepository extends JpaRepository<Floor, Long> {

    List<Floor> findByBuildingIdOrderBySortOrderAscNameAsc(Long buildingId);

    List<Floor> findAllByOrderBySortOrderAscNameAsc();

    boolean existsByBuildingIdAndNameIgnoreCase(Long buildingId, String name);

    boolean existsByBuildingIdAndNameIgnoreCaseAndIdNot(Long buildingId, String name, Long id);

    long countByBuildingIdAndActiveTrue(Long buildingId);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from Floor x where x.id = :id")
    Optional<Floor> findByIdForUpdate(@Param("id") Long id);
    @Query("select f.building.id from Floor f where f.id = :id")
    Optional<Long> findBuildingIdById(@Param("id") Long id);
}
