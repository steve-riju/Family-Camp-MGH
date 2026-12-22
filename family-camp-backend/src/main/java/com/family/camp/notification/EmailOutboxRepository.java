package com.family.camp.notification;

import java.util.Collection;
import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface EmailOutboxRepository extends JpaRepository<EmailOutbox, Long> {

    boolean existsByDedupeKey(String dedupeKey);

    boolean existsByBookingIdAndTemplateCodeAndStatusIn(Long bookingId, EmailOutbox.Template templateCode,
            Collection<EmailOutbox.Status> statuses);

    List<EmailOutbox> findByBookingIdOrderByIdDesc(Long bookingId);
}
