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

/** Razorpay order per checkout attempt. (accommodation_hold_id, booking_id) is a composite FK. */
@Entity
@Table(name = "payment_order")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PaymentOrder {

	public enum Provider { RAZORPAY }

	public enum Status { CREATING, CREATED, ATTEMPTED, PAID, FAILED, EXPIRED, CREATION_FAILED }

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "booking_id", nullable = false, updatable = false)
	private Long bookingId;

	@Column(name = "attempt_no", nullable = false, updatable = false)
	private short attemptNo;

	@Column(name = "accommodation_hold_id", updatable = false)
	private Long accommodationHoldId;

	@Enumerated(EnumType.STRING)
	@Column(name = "provider", nullable = false, updatable = false)
	private Provider provider;

	@Column(name = "provider_order_id")
	private String providerOrderId;

	@Column(name = "receipt", nullable = false, updatable = false)
	private String receipt;

	@Column(name = "amount_paise", nullable = false, updatable = false)
	private long amountPaise;

	@Column(name = "currency", nullable = false, updatable = false, columnDefinition = "char(3)")
	private String currency;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private Status status;

	@Generated(event = EventType.INSERT)
	@Column(name = "created_at", insertable = false, updatable = false)
	private Instant createdAt;

	@Generated(event = { EventType.INSERT, EventType.UPDATE })
	@Column(name = "updated_at", insertable = false, updatable = false)
	private Instant updatedAt;

	@Version
	@Column(name = "version", nullable = false)
	private int version;

	public PaymentOrder(Long bookingId, short attemptNo, Long accommodationHoldId, String receipt, long amountPaise) {
		this.bookingId = bookingId;
		this.attemptNo = attemptNo;
		this.accommodationHoldId = accommodationHoldId;
		this.provider = Provider.RAZORPAY;
		this.receipt = receipt;
		this.amountPaise = amountPaise;
		this.currency = "INR";
		this.status = Status.CREATING;
	}

	public void markCreated(String providerOrderId) {
		requireStatus(Status.CREATING);
		this.providerOrderId = providerOrderId;
		this.status = Status.CREATED;
	}

	public void markCreationFailed() {
		requireStatus(Status.CREATING);
		this.status = Status.CREATION_FAILED;
	}

	public void markPaid() {
		this.status = Status.PAID;
	}

	/** A failed payment attempt; the order itself may still be paid later, so only CREATED/ATTEMPTED move. */
	public void markAttempted() {
		if (status == Status.CREATED) {
			this.status = Status.ATTEMPTED;
		}
	}

	public boolean isOpen() {
		return status == Status.CREATED || status == Status.ATTEMPTED;
	}

	private void requireStatus(Status expected) {
		if (status != expected) {
			throw new IllegalStateException("payment order " + id + " is " + status);
		}
	}
}
