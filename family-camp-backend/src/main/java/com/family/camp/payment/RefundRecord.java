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

/** Refund executed outside the app and recorded here. Linked rows must share booking_id (composite FKs). */
@Entity
@Table(name = "refund_record")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RefundRecord {

	public enum Method { RAZORPAY_DASHBOARD, BANK_TRANSFER, UPI, CASH, OTHER }

	public enum Status { PENDING, PROCESSED, FAILED, CANCELLED }

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "booking_id", nullable = false, updatable = false)
	private Long bookingId;

	@Column(name = "payment_transaction_id", updatable = false)
	private Long paymentTransactionId;

	@Column(name = "booking_modification_id", updatable = false)
	private Long bookingModificationId;

	@Column(name = "payment_review_case_id", updatable = false)
	private Long paymentReviewCaseId;

	@Column(name = "amount_paise", nullable = false)
	private long amountPaise;

	@Column(name = "currency", nullable = false, columnDefinition = "char(3)")
	private String currency;

	@Enumerated(EnumType.STRING)
	@Column(name = "refund_method", nullable = false)
	private Method refundMethod;

	@Column(name = "external_reference")
	private String externalReference;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private Status status;

	@Column(name = "reason", nullable = false)
	private String reason;

	@Column(name = "processed_at")
	private Instant processedAt;

	@Column(name = "recorded_by", nullable = false, updatable = false)
	private Long recordedBy;

	@Column(name = "idempotency_key", updatable = false)
	private String idempotencyKey;

	@Generated(event = EventType.INSERT)
	@Column(name = "created_at", insertable = false, updatable = false)
	private Instant createdAt;

	@Generated(event = { EventType.INSERT, EventType.UPDATE })
	@Column(name = "updated_at", insertable = false, updatable = false)
	private Instant updatedAt;

	@Version
	@Column(name = "version", nullable = false)
	private int version;


	/** Recorded by an admin; the refund itself is executed outside the app (Razorpay dashboard, bank, UPI, cash). */
	public RefundRecord(Long bookingId, Long paymentTransactionId, Long bookingModificationId, Long paymentReviewCaseId,
			long amountPaise, Method method, String externalReference, Status status, String reason, Instant processedAt,
			Long recordedBy) {
		if (status != Status.PENDING && status != Status.PROCESSED) {
			throw new IllegalArgumentException("a new refund record is PENDING or PROCESSED");
		}
		this.bookingId = bookingId;
		this.paymentTransactionId = paymentTransactionId;
		this.bookingModificationId = bookingModificationId;
		this.paymentReviewCaseId = paymentReviewCaseId;
		this.amountPaise = amountPaise;
		this.currency = "INR";
		this.refundMethod = method;
		this.externalReference = externalReference;
		this.status = status;
		this.reason = reason;
		this.processedAt = status == Status.PROCESSED ? processedAt : null;
		this.recordedBy = recordedBy;
	}

	public boolean isPending() {
		return status == Status.PENDING;
	}

	public void markProcessed(String externalReference, Instant processedAt) {
		if (status != Status.PENDING) {
			throw new IllegalStateException("refund " + id + " is " + status);
		}
		this.status = Status.PROCESSED;
		this.processedAt = processedAt;
		if (externalReference != null) {
			this.externalReference = externalReference;
		}
	}
}
