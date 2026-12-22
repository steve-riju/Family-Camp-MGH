package com.family.camp.inventory;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface InventoryPoolRepository extends JpaRepository<InventoryPool, Long> {

    List<InventoryPool> findAllByOrderByNightDateAscAccommodationTypeAscPoolCodeAsc();

    /** [id, type, pool] without loading entities (the caller then locks and refreshes in id order). */
    @Query("select p.id, p.accommodationType, p.poolCode from InventoryPool p")
    List<Object[]> findPoolIdentities();

    /** [id, night, type, pool] for mapping requested places to pool rows. */
    @Query("select p.id, p.nightDate, p.accommodationType, p.poolCode from InventoryPool p")
    List<Object[]> findPoolKeys();
}
