package com.family.camp.notification;

import org.springframework.data.jpa.repository.JpaRepository;

public interface EmailOutboxRepository extends JpaRepository<EmailOutbox, Long> {

    boolean existsByDedupeKey(String dedupeKey);
}
