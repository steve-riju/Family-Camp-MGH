package com.family.camp.notification;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Clock;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.family.camp.audit.AuditAction;
import com.family.camp.audit.AuditService;
import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;
import com.family.camp.config.AppProperties;
import com.family.camp.security.CurrentAdmin;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * In-portal admin notifications. Read state: OPEN = unread, ACKNOWLEDGED = read, RESOLVED = dealt with.
 * One ADMIN role in V1 (D14), so read state is shared by all admins.
 */
@Service
public class AdminNotificationService {

    static final int MAX_PAGE_SIZE = 100;

    public record NotificationRow(long id, String type, String severity, String title, String message,
            String bookingReference, String relatedEntityType, String relatedEntityId, Long reviewCaseId,
            boolean reviewCaseOpen, String status, boolean read, OffsetDateTime createdAt,
            OffsetDateTime acknowledgedAt, OffsetDateTime resolvedAt) {
    }

    public record NotificationPage(List<NotificationRow> items, long total, int page, int size, long unread) {
    }

    public record Counts(long unread, long openReviews) {
    }

    public record ResolveNotificationRequest(@NotBlank @Size(max = 1000) String reason) {
    }

    private final AdminNotificationRepository repository;
    private final JdbcTemplate jdbc;
    private final AuditService audit;
    private final Clock clock;
    private final ZoneId zone;

    public AdminNotificationService(AdminNotificationRepository repository, JdbcTemplate jdbc, AuditService audit,
            Clock clock, AppProperties props) {
        this.repository = repository;
        this.jdbc = jdbc;
        this.audit = audit;
        this.clock = clock;
        this.zone = props.businessZone();
    }

    /** filter: unread | open (not resolved, default) | resolved | all. */
    @Transactional(readOnly = true)
    public NotificationPage list(String filter, int page, int size) {
        int p = Math.max(page, 0);
        int s = Math.min(Math.max(size, 1), MAX_PAGE_SIZE);
        String where = switch (filter == null || filter.isBlank() ? "open" : filter.trim().toLowerCase()) {
            case "unread" -> " WHERE n.status = 'OPEN'";
            case "open" -> " WHERE n.status <> 'RESOLVED'";
            case "resolved" -> " WHERE n.status = 'RESOLVED'";
            case "all" -> "";
            default -> throw new BusinessException(ErrorCode.VALIDATION_ERROR, null, Map.of("filter", "is not a valid value"));
        };
        long total = jdbc.queryForObject("SELECT COUNT(*) FROM admin_notification n" + where, Long.class);
        List<NotificationRow> rows = jdbc.query("""
                SELECT n.id, n.notification_type, n.severity, n.title, n.message, b.public_reference,
                       n.related_entity_type, n.related_entity_id, n.status, n.created_at, n.acknowledged_at, n.resolved_at,
                       (SELECT c.id FROM payment_review_case c
                         WHERE n.related_entity_type = 'payment_transaction'
                           AND c.payment_transaction_id = CAST(n.related_entity_id AS UNSIGNED)
                         ORDER BY c.id LIMIT 1) AS review_case_id,
                       (SELECT c.status FROM payment_review_case c
                         WHERE n.related_entity_type = 'payment_transaction'
                           AND c.payment_transaction_id = CAST(n.related_entity_id AS UNSIGNED)
                         ORDER BY c.id LIMIT 1) AS review_case_status
                  FROM admin_notification n
                  LEFT JOIN booking b ON b.id = n.booking_id""" + where
                + " ORDER BY n.status = 'OPEN' DESC, n.created_at DESC, n.id DESC LIMIT ? OFFSET ?",
                (rs, i) -> new NotificationRow(rs.getLong("id"), rs.getString("notification_type"),
                        rs.getString("severity"), rs.getString("title"), rs.getString("message"),
                        rs.getString("public_reference"), rs.getString("related_entity_type"),
                        rs.getString("related_entity_id"), rs.getObject("review_case_id", Long.class),
                        "OPEN".equals(rs.getString("review_case_status")), rs.getString("status"),
                        !"OPEN".equals(rs.getString("status")), ist(rs, "created_at"), ist(rs, "acknowledged_at"),
                        ist(rs, "resolved_at")),
                s, (long) p * s);
        return new NotificationPage(rows, total, p, s, counts().unread());
    }

    @Transactional(readOnly = true)
    public Counts counts() {
        return jdbc.queryForObject("""
                SELECT (SELECT COUNT(*) FROM admin_notification WHERE status = 'OPEN'),
                       (SELECT COUNT(*) FROM payment_review_case WHERE status = 'OPEN')""",
                (rs, i) -> new Counts(rs.getLong(1), rs.getLong(2)));
    }

    @Transactional
    public void markRead(long id) {
        find(id).markRead(CurrentAdmin.require().id(), clock.instant());
    }

    @Transactional
    public void markUnread(long id) {
        find(id).markUnread();
    }

    @Transactional
    public int markAllRead() {
        Long adminId = CurrentAdmin.require().id();
        List<AdminNotification> unread = repository.findByStatus(AdminNotification.Status.OPEN);
        unread.forEach(n -> n.markRead(adminId, clock.instant()));
        return unread.size();
    }

    /**
     * Closes a notification that needs no further work (e.g. an unmatched payment checked in the Razorpay
     * dashboard). Notifications about a payment with an open review case are closed by resolving that case.
     */
    @Transactional
    public void resolve(long id, ResolveNotificationRequest req) {
        AdminNotification n = repository.findByIdForUpdate(id).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
        if (n.getStatus() == AdminNotification.Status.RESOLVED) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION, "This notification is already resolved.");
        }
        if ("payment_transaction".equals(n.getRelatedEntityType()) && jdbc.queryForObject("""
                SELECT COUNT(*) FROM payment_review_case WHERE status = 'OPEN' AND payment_transaction_id = ?""",
                Long.class, Long.valueOf(n.getRelatedEntityId())) > 0) {
            throw new BusinessException(ErrorCode.INVALID_STATE_TRANSITION,
                    "Resolve the linked payment review case instead.");
        }
        Map<String, Object> before = new LinkedHashMap<>();
        before.put("status", n.getStatus().name());
        before.put("type", n.getNotificationType().name());
        n.resolve(CurrentAdmin.require().id(), clock.instant());
        Map<String, Object> after = new LinkedHashMap<>(before);
        after.put("status", n.getStatus().name());
        audit.recordAdmin(AuditAction.NOTIFICATION_RESOLVED, "admin_notification", n.getId(), req.reason().trim(),
                before, after);
    }

    private AdminNotification find(long id) {
        return repository.findById(id).orElseThrow(() -> new BusinessException(ErrorCode.NOT_FOUND));
    }

    private OffsetDateTime ist(ResultSet rs, String column) throws SQLException {
        LocalDateTime t = rs.getObject(column, LocalDateTime.class);
        return t == null ? null : t.atOffset(ZoneOffset.UTC).atZoneSameInstant(zone).toOffsetDateTime();
    }
}
