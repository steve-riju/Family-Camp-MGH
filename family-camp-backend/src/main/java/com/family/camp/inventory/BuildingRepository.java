package com.family.camp.inventory;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

public interface BuildingRepository extends JpaRepository<Building, Long> {

    List<Building> findAllByOrderBySortOrderAscNameAsc();

    /** Case-insensitive like the column collation (uk_building_name). */
    boolean existsByNameIgnoreCase(String name);

    boolean existsByNameIgnoreCaseAndIdNot(String name, Long id);
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select x from Building x where x.id = :id")
    Optional<Building> findByIdForUpdate(@Param("id") Long id);
}
