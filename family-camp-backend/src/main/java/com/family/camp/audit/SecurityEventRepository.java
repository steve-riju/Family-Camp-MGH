package com.family.camp.audit;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface SecurityEventRepository extends JpaRepository<SecurityEvent, Long> {

    List<SecurityEvent> findBySubjectHashOrderByIdAsc(String subjectHash);
}
