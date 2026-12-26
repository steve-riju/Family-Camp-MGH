package com.family.camp.notification;

import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailException;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.mail.javamail.MimeMessageHelper;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.family.camp.config.AppProperties;

/**
 * Sends due {@code email_outbox} rows (D7, docs/09 §7 step 7). Rows are claimed in a short transaction
 * (FOR UPDATE SKIP LOCKED → SENDING with a lease), sent outside any transaction, then marked SENT, FAILED
 * (retry with back-off) or DEAD. A failed email never changes a booking or payment. Errors are stored as short
 * category messages only: no addresses, no provider payloads.
 */
@Service
public class EmailDispatcher {

    private static final Logger log = LoggerFactory.getLogger(EmailDispatcher.class);
    static final int BATCH = 20;
    static final Duration LEASE = Duration.ofMinutes(5);
    private static final Duration[] BACKOFF = { Duration.ofMinutes(1), Duration.ofMinutes(5), Duration.ofMinutes(15),
            Duration.ofHours(1), Duration.ofHours(3) };

    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;
    private final ObjectProvider<JavaMailSender> senders;
    private final EmailRenderer renderer;
    private final AppProperties.Mail mail;
    private final String password;
    private final Clock clock;
    private volatile boolean disabledLogged;

    public EmailDispatcher(JdbcTemplate jdbc, TransactionTemplate tx, ObjectProvider<JavaMailSender> senders,
            EmailRenderer renderer, AppProperties props, @Value("${spring.mail.password:}") String password,
            Clock clock) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.senders = senders;
        this.renderer = renderer;
        this.mail = props.mail();
        this.password = password == null ? "" : password;
        this.clock = clock;
    }

    /** Sending needs the switch on, a sender address, an SMTP password and a configured mail sender. */
    public boolean ready() {
        return mail.enabled() && !mail.from().isEmpty() && !password.isBlank() && senders.getIfAvailable() != null;
    }

    @Scheduled(fixedDelay = 30_000, initialDelay = 30_000)
    public void run() {
        if (!ready()) {
            if (!disabledLogged) {
                log.info("Email sending is off (needs MAIL_PASSWORD and a sender address); emails stay queued.");
                disabledLogged = true;
            }
            return;
        }
        dispatchDue();
    }

    /** Sends one batch of due rows; returns how many were attempted. */
    public int dispatchDue() {
        List<Long> ids = claim();
        for (Long id : ids) {
            deliver(id);
        }
        return ids.size();
    }

    private List<Long> claim() {
        return tx.execute(s -> {
            Instant now = clock.instant();
            Timestamp ts = Timestamp.from(now);
            List<Long> ids = jdbc.queryForList("""
                    SELECT id FROM email_outbox
                     WHERE (status IN ('PENDING','FAILED') AND next_attempt_at <= ?)
                        OR (status = 'SENDING' AND locked_until < ?)
                     ORDER BY next_attempt_at, id LIMIT ? FOR UPDATE SKIP LOCKED""", Long.class, ts, ts, BATCH);
            List<Long> claimed = new java.util.ArrayList<>();
            for (Long id : ids) {
                // A lapsed lease that already used every attempt cannot be retried.
                int dead = jdbc.update("""
                        UPDATE email_outbox SET status = 'DEAD', locked_until = NULL,
                               last_error = 'Sending did not finish; no attempts left'
                         WHERE id = ? AND attempt_count >= max_attempts""", id);
                if (dead == 0) {
                    jdbc.update("""
                            UPDATE email_outbox SET status = 'SENDING', attempt_count = attempt_count + 1,
                                   locked_until = ? WHERE id = ?""", Timestamp.from(now.plus(LEASE)), id);
                    claimed.add(id);
                }
            }
            return claimed;
        });
    }

    private void deliver(long id) {
        var row = jdbc.queryForMap("""
                SELECT booking_id, gift_offering_id, template_code, recipient_email, dedupe_key, attempt_count, max_attempts
                  FROM email_outbox WHERE id = ?""", id);
        int attempts = ((Number) row.get("attempt_count")).intValue();
        int max = ((Number) row.get("max_attempts")).intValue();
        Object bookingId = row.get("booking_id");
        Object giftOfferingId = row.get("gift_offering_id");
        EmailOutbox.Template template = EmailOutbox.Template.valueOf((String) row.get("template_code"));
        Optional<EmailRenderer.Message> message;
        try {
            message = giftOfferingId != null && template == EmailOutbox.Template.GIFT_OFFERING_RECEIPT
                    ? renderer.renderGiftOffering(((Number) giftOfferingId).longValue())
                    : bookingId == null ? Optional.empty()
                    : renderer.render(template, ((Number) bookingId).longValue(), (String) row.get("dedupe_key"));
        } catch (RuntimeException e) {
            log.warn("Email {} could not be prepared: {}", id, e.getClass().getSimpleName());
            fail(id, attempts, max, "Could not prepare the email");
            return;
        }
        if (message.isEmpty()) {
            markDead(id, "No email content for this template yet");
            return;
        }
        try {
            JavaMailSender sender = senders.getObject();
            MimeMessage mime = sender.createMimeMessage();
            MimeMessageHelper h = new MimeMessageHelper(mime, true, StandardCharsets.UTF_8.name());
            h.setFrom(new InternetAddress(mail.from(), mail.fromName(), StandardCharsets.UTF_8.name()));
            h.setTo((String) row.get("recipient_email"));
            h.setSubject(message.get().subject());
            h.setText(message.get().text(), message.get().html());
            sender.send(mime);
            jdbc.update("""
                    UPDATE email_outbox SET status = 'SENT', sent_at = ?, locked_until = NULL, last_error = NULL,
                           provider_message_id = ? WHERE id = ? AND status = 'SENDING'""",
                    Timestamp.from(clock.instant()), truncate(mime.getMessageID(), 128), id);
        } catch (MailAuthenticationException e) {
            log.warn("Email {} not sent: SMTP login was refused", id);
            fail(id, attempts, max, "SMTP login was refused; check MAIL_USERNAME and MAIL_PASSWORD");
        } catch (MessagingException | UnsupportedEncodingException e) {
            log.warn("Email {} not sent: invalid message ({})", id, e.getClass().getSimpleName());
            markDead(id, "The recipient address or message is invalid");
        } catch (MailException e) {
            log.warn("Email {} not sent: {}", id, e.getClass().getSimpleName());
            fail(id, attempts, max, "The mail server did not accept the email; will retry");
        }
    }

    private void fail(long id, int attempts, int max, String reason) {
        if (attempts >= max) {
            markDead(id, reason);
            return;
        }
        Duration wait = BACKOFF[Math.min(attempts - 1, BACKOFF.length - 1)];
        jdbc.update("""
                UPDATE email_outbox SET status = 'FAILED', locked_until = NULL, last_error = ?, next_attempt_at = ?
                 WHERE id = ? AND status = 'SENDING'""", reason, Timestamp.from(clock.instant().plus(wait)), id);
    }

    private void markDead(long id, String reason) {
        jdbc.update("UPDATE email_outbox SET status = 'DEAD', locked_until = NULL, last_error = ? WHERE id = ?",
                reason, id);
    }

    private static String truncate(String s, int max) {
        return s == null ? null : s.length() <= max ? s : s.substring(0, max);
    }
}
