package com.family.camp.notification;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import jakarta.persistence.LockModeType;

public interface AdminNotificationRepository extends JpaRepository<AdminNotification, Long> {

    boolean existsByDedupeKey(String dedupeKey);

    List<AdminNotification> findByRelatedEntityTypeAndRelatedEntityIdAndStatusNot(String relatedEntityType,
            String relatedEntityId, AdminNotification.Status status);

    List<AdminNotification> findByStatus(AdminNotification.Status status);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select n from AdminNotification n where n.id = :id")
    Optional<AdminNotification> findByIdForUpdate(@Param("id") Long id);
}
