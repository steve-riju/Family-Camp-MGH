package com.family.camp.gift;

import java.time.Instant;

import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

import com.family.camp.payment.PaymentTransaction.Status;
import com.family.camp.payment.PaymentTransaction.VerifiedVia;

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

/** One Razorpay payment on a standalone gift offering's order (history is kept; one row per payment id). */
@Entity
@Table(name = "gift_offering_payment")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GiftOfferingPayment {

	public enum Result { APPLIED, DUPLICATE_PAYMENT, AMOUNT_MISMATCH }

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "gift_offering_id", nullable = false, updatable = false)
	private Long giftOfferingId;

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

	@Enumerated(EnumType.STRING)
	@Column(name = "application_result")
	private Result applicationResult;

	@Column(name = "applied_at")
	private Instant appliedAt;

	@Generated(event = EventType.INSERT)
	@Column(name = "created_at", insertable = false, updatable = false)
	private Instant createdAt;

	@Generated(event = { EventType.INSERT, EventType.UPDATE })
	@Column(name = "updated_at", insertable = false, updatable = false)
	private Instant updatedAt;

	@Version
	@Column(name = "version", nullable = false)
	private int version;

	public GiftOfferingPayment(Long giftOfferingId, String providerPaymentId, long amountPaise, String currency,
			String method, VerifiedVia via, boolean signatureVerified) {
		this.giftOfferingId = giftOfferingId;
		this.providerPaymentId = providerPaymentId;
		this.status = Status.CREATED;
		this.amountPaise = amountPaise;
		this.currency = currency;
		this.method = method;
		this.firstVerifiedVia = via;
		this.signatureVerified = signatureVerified;
	}

	/** Monotonic like payment_transaction: CREATED → AUTHORIZED → CAPTURED; a late FAILED never downgrades a capture. */
	public void advance(Status next, long amountPaise, String currency, String method, String errorCode,
			String errorDescription, boolean signatureVerified, Instant now) {
		this.signatureVerified |= signatureVerified;
		if (method != null) {
			this.method = truncate(method, 32);
		}
		if (next == status || status == Status.CAPTURED || status == Status.FAILED && next != Status.CAPTURED
				|| status == Status.AUTHORIZED && next == Status.CREATED) {
			return;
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
	}

	public boolean isApplied() {
		return appliedAt != null;
	}

	public void markApplied(Result result, Instant now) {
		if (appliedAt != null) {
			throw new IllegalStateException("gift payment " + id + " already applied");
		}
		this.applicationResult = result;
		this.appliedAt = now;
	}

	private static String truncate(String value, int max) {
		return value == null || value.length() <= max ? value : value.substring(0, max);
	}
}
