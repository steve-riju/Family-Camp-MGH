package com.family.camp.settings;

import java.time.LocalDate;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface CampDateRepository extends JpaRepository<CampDate, LocalDate> {

    List<CampDate> findAllByOrderBySortOrderAsc();
}
