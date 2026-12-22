package com.family.camp.notification;

import org.springframework.data.jpa.repository.JpaRepository;

public interface AdminNotificationRepository extends JpaRepository<AdminNotification, Long> {

    boolean existsByDedupeKey(String dedupeKey);
}
