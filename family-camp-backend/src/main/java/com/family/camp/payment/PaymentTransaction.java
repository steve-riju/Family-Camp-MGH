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

/**
 * One row per Razorpay payment id (payment-level idempotency, docs/17 §7.7). Status only moves
 * forward; applied_at is set exactly once under the booking lock.
 */
@Entity
@Table(name = "payment_transaction")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PaymentTransaction {

	public enum Status { CREATED, AUTHORIZED, CAPTURED, FAILED }

	public enum VerifiedVia { CHECKOUT_CALLBACK, WEBHOOK, RECONCILIATION, ADMIN_RECONCILE }

	public enum ApplicationResult {
		CONFIRMED, CONFIRMED_LATE_RERESERVED, PAYMENT_REVIEW, DUPLICATE_PAYMENT, AMOUNT_MISMATCH, CANCELLED_BOOKING
	}

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "payment_order_id", nullable = false, updatable = false)
	private Long paymentOrderId;

	@Column(name = "booking_id", nullable = false, updatable = false)
	private Long bookingId;

	@Column(name = "provider_payment_id", nullable = false, updatable = false)
	private String providerPaymentId;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private Status status;

	@Column(name = "amount_paise", nullable = false)
	private long amountPaise;

	@Column(name = "currency", nullable = false, columnDefinition = "char(3)")
	private String currency;

	@Column(name = "method")
	private String method;

	@Enumerated(EnumType.STRING)
	@Column(name = "first_verified_via", nullable = false, updatable = false)
	private VerifiedVia firstVerifiedVia;

	@Column(name = "signature_verified", nullable = false)
	private boolean signatureVerified;

	@Column(name = "captured_at")
	private Instant capturedAt;

	@Column(name = "failed_at")
	private Instant failedAt;

	@Column(name = "error_code")
	private String errorCode;

	@Column(name = "error_description")
	private String errorDescription;

	@Column(name = "applied_at")
	private Instant appliedAt;

	@Enumerated(EnumType.STRING)
	@Column(name = "application_result")
	private ApplicationResult applicationResult;

	@Generated(event = EventType.INSERT)
	@Column(name = "created_at", insertable = false, updatable = false)
	private Instant createdAt;

	@Generated(event = { EventType.INSERT, EventType.UPDATE })
	@Column(name = "updated_at", insertable = false, updatable = false)
	private Instant updatedAt;

	@Version
	@Column(name = "version", nullable = false)
	private int version;

	public PaymentTransaction(Long paymentOrderId, Long bookingId, String providerPaymentId, Status status,
			long amountPaise, String currency, String method, VerifiedVia firstVerifiedVia, boolean signatureVerified) {
		this.paymentOrderId = paymentOrderId;
		this.bookingId = bookingId;
		this.providerPaymentId = providerPaymentId;
		this.status = status;
		this.amountPaise = amountPaise;
		this.currency = currency;
		this.method = method;
		this.firstVerifiedVia = firstVerifiedVia;
		this.signatureVerified = signatureVerified;
	}

	/**
	 * Monotonic status (docs/17 §7.5 step 2): CREATED → AUTHORIZED → CAPTURED; FAILED only from CREATED or
	 * AUTHORIZED. A late failure never downgrades a capture. Returns true if the status changed.
	 */
	public boolean advance(Status next, long amountPaise, String currency, String method, String errorCode,
			String errorDescription, boolean signatureVerified, Instant now) {
		this.signatureVerified |= signatureVerified;
		if (method != null) {
			this.method = method;
		}
		if (next == status || status == Status.CAPTURED || status == Status.FAILED && next != Status.CAPTURED
				|| status == Status.AUTHORIZED && next == Status.CREATED) {
			return false;
		}
		this.status = next;
		this.amountPaise = amountPaise;
		this.currency = currency;
		if (next == Status.CAPTURED) {
			this.capturedAt = now;
		} else if (next == Status.FAILED) {
			this.failedAt = now;
			this.errorCode = truncate(errorCode, 64);
			this.errorDescription = truncate(errorDescription, 255);
		}
		return true;
	}

	public boolean isApplied() {
		return appliedAt != null;
	}

	public void markApplied(ApplicationResult result, Instant now) {
		if (appliedAt != null) {
			throw new IllegalStateException("payment transaction " + id + " already applied");
		}
		this.applicationResult = result;
		this.appliedAt = now;
	}

	private static String truncate(String value, int max) {
		return value == null || value.length() <= max ? value : value.substring(0, max);
	}
}
