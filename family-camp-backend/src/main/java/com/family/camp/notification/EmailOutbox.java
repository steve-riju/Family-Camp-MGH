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

/** Transactional outbox for English-only emails (D7); dedupe_key prevents double sends. */
@Entity
@Table(name = "email_outbox")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class EmailOutbox {

	public enum Template {
		BOOKING_CONFIRMATION, PAYMENT_RECEIPT, ROOM_ALLOCATION, BOOKING_MODIFIED, BOOKING_CANCELLED, REFUND_RECORDED,
		/** V14 standalone gift offering receipt; tied to gift_offering_id, never to a booking. */
		GIFT_OFFERING_RECEIPT
	}

	public enum Status { PENDING, SENDING, SENT, FAILED, DEAD }

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "booking_id", updatable = false)
	private Long bookingId;

	@Column(name = "gift_offering_id", updatable = false)
	private Long giftOfferingId;

	@Enumerated(EnumType.STRING)
	@Column(name = "template_code", nullable = false, updatable = false)
	private Template templateCode;

	@Column(name = "recipient_email", nullable = false, updatable = false)
	private String recipientEmail;

	@Column(name = "dedupe_key", nullable = false, updatable = false)
	private String dedupeKey;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private Status status;

	@Column(name = "attempt_count", nullable = false)
	private short attemptCount;

	@Column(name = "max_attempts", nullable = false)
	private short maxAttempts;

	@Column(name = "next_attempt_at", nullable = false)
	private Instant nextAttemptAt;

	@Column(name = "locked_until")
	private Instant lockedUntil;

	@Column(name = "last_error")
	private String lastError;

	@Column(name = "provider_message_id")
	private String providerMessageId;

	@Generated(event = EventType.INSERT)
	@Column(name = "created_at", insertable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "sent_at")
	private Instant sentAt;

	public EmailOutbox(Long bookingId, Template templateCode, String recipientEmail, String dedupeKey, Instant now) {
		this.bookingId = bookingId;
		this.templateCode = templateCode;
		this.recipientEmail = recipientEmail;
		this.dedupeKey = dedupeKey;
		this.status = Status.PENDING;
		this.attemptCount = 0;
		this.maxAttempts = 6;
		this.nextAttemptAt = now;
	}

	/** Receipt for a standalone gift offering (V14). */
	public static EmailOutbox giftOfferingReceipt(Long giftOfferingId, String recipientEmail, String dedupeKey, Instant now) {
		EmailOutbox e = new EmailOutbox(null, Template.GIFT_OFFERING_RECEIPT, recipientEmail, dedupeKey, now);
		e.giftOfferingId = giftOfferingId;
		return e;
	}
}
