package com.family.camp.notification;

import java.time.Clock;
import java.util.List;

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

    /** V14: receipt email for a verified standalone gift offering; the dedupe key makes webhook redeliveries harmless. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void queueGiftOfferingReceipt(Long giftOfferingId, String recipient, String dedupeKey) {
        if (recipient == null || recipient.isBlank() || outbox.existsByDedupeKey(dedupeKey)) {
            return;
        }
        outbox.save(EmailOutbox.giftOfferingReceipt(giftOfferingId, recipient, dedupeKey, clock.instant()));
    }

    /**
     * Room details change (D7: an email on each change). The email shows the booking's rooms as they are when it is
     * sent, so a change made while an earlier room email is still unsent is covered by that email.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void queueRoomAllocationEmail(Long bookingId, String recipient, String dedupeKey) {
        if (recipient == null || recipient.isBlank() || outbox.existsByBookingIdAndTemplateCodeAndStatusIn(bookingId,
                EmailOutbox.Template.ROOM_ALLOCATION, List.of(EmailOutbox.Status.PENDING, EmailOutbox.Status.FAILED))) {
            return;
        }
        queueEmail(bookingId, EmailOutbox.Template.ROOM_ALLOCATION, recipient, dedupeKey);
    }
}
