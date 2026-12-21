package com.family.camp.audit;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AuditLogRepository extends JpaRepository<AuditLog, Long> {

    List<AuditLog> findByEntityTypeAndEntityIdOrderByIdDesc(String entityType, String entityId);

    List<AuditLog> findByActionOrderByIdDesc(String action);
}
