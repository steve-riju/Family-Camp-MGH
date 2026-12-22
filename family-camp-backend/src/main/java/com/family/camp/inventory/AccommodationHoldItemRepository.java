package com.family.camp.inventory;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AccommodationHoldItemRepository extends JpaRepository<AccommodationHoldItem, Long> {

    List<AccommodationHoldItem> findByHoldIdOrderById(Long holdId);
}
