package com.family.camp.pricing;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

public interface PricingVersionRepository extends JpaRepository<PricingVersion, Long> {

    boolean existsByStatus(PricingVersion.Status status);

    /** The published (LOCKED) version if any, else the newest DRAFT. */
    @Query("select p from PricingVersion p order by case when p.status = 'LOCKED' then 0 else 1 end, p.id desc limit 1")
    Optional<PricingVersion> findCurrent();

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from PricingVersion p where p.id = :id")
    Optional<PricingVersion> findByIdForUpdate(@Param("id") Long id);
}
