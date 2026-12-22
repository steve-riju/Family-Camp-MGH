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
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.Immutable;
import org.hibernate.generator.EventType;

/** Extra amount collected outside Razorpay checkout after a D9 edit (insert-only). */
@Entity
@Immutable
@Table(name = "manual_collection")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ManualCollection {

	public enum Method { CASH, UPI, BANK_TRANSFER, RAZORPAY_PAYMENT_LINK, OTHER }

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "booking_id", nullable = false)
	private Long bookingId;

	@Column(name = "booking_modification_id")
	private Long bookingModificationId;

	@Column(name = "amount_paise", nullable = false)
	private long amountPaise;

	@Column(name = "currency", nullable = false, columnDefinition = "char(3)")
	private String currency;

	@Enumerated(EnumType.STRING)
	@Column(name = "collection_method", nullable = false)
	private Method collectionMethod;

	@Column(name = "external_reference")
	private String externalReference;

	@Column(name = "received_at", nullable = false)
	private Instant receivedAt;

	@Column(name = "note")
	private String note;

	@Column(name = "recorded_by", nullable = false)
	private Long recordedBy;

	@Column(name = "idempotency_key")
	private String idempotencyKey;

	@Generated(event = EventType.INSERT)
	@Column(name = "created_at", insertable = false, updatable = false)
	private Instant createdAt;


	/** A12: money collected outside Razorpay checkout; never touches payment_transaction. */
	public ManualCollection(Long bookingId, Long bookingModificationId, long amountPaise, Method method,
			String externalReference, Instant receivedAt, String note, Long recordedBy, String idempotencyKey) {
		this.bookingId = bookingId;
		this.bookingModificationId = bookingModificationId;
		this.amountPaise = amountPaise;
		this.currency = "INR";
		this.collectionMethod = method;
		this.externalReference = externalReference;
		this.receivedAt = receivedAt;
		this.note = note;
		this.recordedBy = recordedBy;
		this.idempotencyKey = idempotencyKey;
	}
}
