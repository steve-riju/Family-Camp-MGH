package com.family.camp.notification;

import java.time.Clock;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * In-portal admin notifications (D10) and the email outbox (D7), both written in the caller's transaction and
 * de-duplicated by key. Messages carry the booking reference only, never mobile numbers or email addresses.
 * Emails are English only (decision 5); sending is a separate worker (provider pending).
 */
@Service
public class NotificationService {

    private final AdminNotificationRepository notifications;
    private final EmailOutboxRepository outbox;
    private final Clock clock;

    public NotificationService(AdminNotificationRepository notifications, EmailOutboxRepository outbox, Clock clock) {
        this.notifications = notifications;
        this.outbox = outbox;
        this.clock = clock;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void notifyAdmins(AdminNotification.Type type, AdminNotification.Severity severity, String title,
            String message, Long bookingId, String relatedEntityType, Object relatedEntityId, String dedupeKey) {
        if (dedupeKey != null && notifications.existsByDedupeKey(dedupeKey)) {
            return;
        }
        notifications.save(new AdminNotification(type, severity, title, message, bookingId, relatedEntityType,
                relatedEntityId == null ? null : relatedEntityId.toString(), dedupeKey));
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void queueEmail(Long bookingId, EmailOutbox.Template template, String recipient, String dedupeKey) {
        if (recipient == null || recipient.isBlank() || outbox.existsByDedupeKey(dedupeKey)) {
            return;
        }
        outbox.save(new EmailOutbox(bookingId, template, recipient, dedupeKey, clock.instant()));
    }
}
