package com.family.camp.payment;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

/** Payment exception awaiting manual admin resolution (D10, B4). */
@Entity
@Table(name = "payment_review_case")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PaymentReviewCase {

	public enum Reason {
		LATE_PAYMENT_NO_INVENTORY, AMOUNT_MISMATCH, CURRENCY_MISMATCH, DUPLICATE_PAYMENT,
		CANCELLED_BOOKING_PAYMENT, RECONCILIATION_MISMATCH
	}

	public enum Status { OPEN, RESOLVED }

	public enum Resolution {
		ACCOMMODATION_PROVIDED, ALTERNATIVE_ACCEPTED, CONFIRMED_WITHOUT_ACCOMMODATION, BOOKING_REINSTATED,
		REFUND_RECORDED, NO_ACTION_REQUIRED
	}

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "booking_id", nullable = false, updatable = false)
	private Long bookingId;

	@Column(name = "payment_transaction_id", updatable = false)
	private Long paymentTransactionId;

	@Enumerated(EnumType.STRING)
	@Column(name = "reason", nullable = false, updatable = false)
	private Reason reason;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private Status status;

	@Enumerated(EnumType.STRING)
	@Column(name = "resolution")
	private Resolution resolution;

	@Column(name = "resolution_note")
	private String resolutionNote;

	@Column(name = "resolved_by")
	private Long resolvedBy;

	@Column(name = "resolved_at")
	private Instant resolvedAt;

	@Generated(event = EventType.INSERT)
	@Column(name = "created_at", insertable = false, updatable = false)
	private Instant createdAt;

	@Version
	@Column(name = "version", nullable = false)
	private int version;

	public PaymentReviewCase(Long bookingId, Long paymentTransactionId, Reason reason) {
		this.bookingId = bookingId;
		this.paymentTransactionId = paymentTransactionId;
		this.reason = reason;
		this.status = Status.OPEN;
	}

	public boolean isOpen() {
		return status == Status.OPEN;
	}

	public void resolve(Resolution resolution, String note, Long adminId, Instant now) {
		if (status != Status.OPEN) {
			throw new IllegalStateException("review case " + id + " is already resolved");
		}
		this.status = Status.RESOLVED;
		this.resolution = resolution;
		this.resolutionNote = note;
		this.resolvedBy = adminId;
		this.resolvedAt = now;
	}
}
