package com.family.camp.notification;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

/** In-portal notification for the shared admin queue (D10); dedupe_key prevents repeats. */
@Entity
@Table(name = "admin_notification")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminNotification {

	public enum Type {
		LATE_PAYMENT_REVIEW, PAYMENT_AFTER_REGISTRATION_CLOSE, PAYMENT_AMOUNT_MISMATCH, DUPLICATE_PAYMENT,
		WEBHOOK_FAILURE, UNMATCHED_PAYMENT, CANCELLED_BOOKING_PAYMENT, STALE_PENDING_PAYMENT,
		INVENTORY_DISCREPANCY, EMAIL_FAILURE, DUPLICATE_PARTICIPANT_SUSPECTED
	}

	public enum Severity { INFO, WARNING, CRITICAL }

	public enum Status { OPEN, ACKNOWLEDGED, RESOLVED }

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Generated(event = EventType.INSERT)
	@Column(name = "created_at", insertable = false, updatable = false)
	private Instant createdAt;

	@Enumerated(EnumType.STRING)
	@Column(name = "notification_type", nullable = false, updatable = false)
	private Type notificationType;

	@Enumerated(EnumType.STRING)
	@Column(name = "severity", nullable = false)
	private Severity severity;

	@Column(name = "title", nullable = false)
	private String title;

	@Column(name = "message", nullable = false)
	private String message;

	@Column(name = "booking_id")
	private Long bookingId;

	@Column(name = "related_entity_type")
	private String relatedEntityType;

	@Column(name = "related_entity_id")
	private String relatedEntityId;

	@Column(name = "dedupe_key", updatable = false)
	private String dedupeKey;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private Status status;

	@Column(name = "acknowledged_by")
	private Long acknowledgedBy;

	@Column(name = "acknowledged_at")
	private Instant acknowledgedAt;

	@Column(name = "resolved_at")
	private Instant resolvedAt;

	public AdminNotification(Type notificationType, Severity severity, String title, String message, Long bookingId,
			String relatedEntityType, String relatedEntityId, String dedupeKey) {
		this.notificationType = notificationType;
		this.severity = severity;
		this.title = title;
		this.message = message;
		this.bookingId = bookingId;
		this.relatedEntityType = relatedEntityType;
		this.relatedEntityId = relatedEntityId;
		this.dedupeKey = dedupeKey;
		this.status = Status.OPEN;
	}

	/** Read/unread: OPEN = unread, ACKNOWLEDGED = read, RESOLVED = dealt with. */
	public void markRead(Long adminId, Instant now) {
		if (status == Status.OPEN) {
			this.status = Status.ACKNOWLEDGED;
			this.acknowledgedBy = adminId;
			this.acknowledgedAt = now;
		}
	}

	public void markUnread() {
		if (status == Status.ACKNOWLEDGED) {
			this.status = Status.OPEN;
			this.acknowledgedBy = null;
			this.acknowledgedAt = null;
		}
	}

	public void resolve(Long adminId, Instant now) {
		if (status == Status.RESOLVED) {
			return;
		}
		if (acknowledgedBy == null) {
			this.acknowledgedBy = adminId;
			this.acknowledgedAt = now;
		}
		this.status = Status.RESOLVED;
		this.resolvedAt = now;
	}
}
