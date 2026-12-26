package com.family.camp.gift;

import java.time.Instant;

import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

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

/** A standalone gift offering (V14): independent of bookings and of the booking-level gift. */
@Entity
@Table(name = "gift_offering")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GiftOffering {

	/** CREATING → PENDING (order exists) → PAID; FAILED / EXPIRED can still become PAID if a payment arrives. */
	public enum Status { CREATING, CREATION_FAILED, PENDING, PAID, FAILED, EXPIRED }

	public enum RefundStatus { NONE, PARTIALLY_REFUNDED, REFUNDED }

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "receipt_number", nullable = false, updatable = false)
	private String receiptNumber;

	@Column(name = "access_token", nullable = false, updatable = false, columnDefinition = "char(43)")
	private String accessToken;

	@Column(name = "contributor_name", updatable = false)
	private String contributorName;

	@Column(name = "contributor_mobile", updatable = false)
	private String contributorMobile;

	@Column(name = "contributor_email", updatable = false)
	private String contributorEmail;

	@Column(name = "amount_paise", nullable = false, updatable = false)
	private long amountPaise;

	@Column(name = "currency", nullable = false, updatable = false, columnDefinition = "char(3)")
	private String currency;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private Status status;

	@Column(name = "provider", nullable = false, updatable = false)
	private String provider;

	@Column(name = "provider_order_id")
	private String providerOrderId;

	@Column(name = "provider_payment_id")
	private String providerPaymentId;

	@Column(name = "payment_method")
	private String paymentMethod;

	@Enumerated(EnumType.STRING)
	@Column(name = "verified_via")
	private VerifiedVia verifiedVia;

	@Column(name = "paid_at")
	private Instant paidAt;

	@Column(name = "refunded_paise", nullable = false)
	private long refundedPaise;

	@Enumerated(EnumType.STRING)
	@Column(name = "refund_status", nullable = false)
	private RefundStatus refundStatus;

	@Column(name = "idempotency_key", nullable = false, updatable = false)
	private String idempotencyKey;

	@Column(name = "request_hash", nullable = false, updatable = false, columnDefinition = "char(64)")
	private String requestHash;

	@Generated(event = EventType.INSERT)
	@Column(name = "created_at", insertable = false, updatable = false)
	private Instant createdAt;

	@Generated(event = { EventType.INSERT, EventType.UPDATE })
	@Column(name = "updated_at", insertable = false, updatable = false)
	private Instant updatedAt;

	@Version
	@Column(name = "version", nullable = false)
	private int version;

	public GiftOffering(String receiptNumber, String accessToken, String contributorName, String contributorMobile,
			String contributorEmail, long amountPaise, String idempotencyKey, String requestHash) {
		this.receiptNumber = receiptNumber;
		this.accessToken = accessToken;
		this.contributorName = contributorName;
		this.contributorMobile = contributorMobile;
		this.contributorEmail = contributorEmail;
		this.amountPaise = amountPaise;
		this.currency = "INR";
		this.status = Status.CREATING;
		this.provider = "RAZORPAY";
		this.refundStatus = RefundStatus.NONE;
		this.idempotencyKey = idempotencyKey;
		this.requestHash = requestHash;
	}

	public void markOrderCreated(String providerOrderId) {
		require(status == Status.CREATING);
		this.providerOrderId = providerOrderId;
		this.status = Status.PENDING;
	}

	public void markCreationFailed() {
		require(status == Status.CREATING);
		this.status = Status.CREATION_FAILED;
	}

	/** Retry after a failed order creation (same idempotency key). */
	public void restartCreation() {
		require(status == Status.CREATION_FAILED);
		this.status = Status.CREATING;
	}

	/** Only a verified capture of the full amount reaches here (the caller holds the offering lock). */
	public void markPaid(String providerPaymentId, String method, VerifiedVia via, Instant now) {
		require(isPayable());
		this.status = Status.PAID;
		this.providerPaymentId = providerPaymentId;
		this.paymentMethod = method;
		this.verifiedVia = via;
		this.paidAt = now;
	}

	/** A failed attempt; the order stays payable (the visitor may try again). */
	public void markFailed() {
		if (status == Status.PENDING || status == Status.EXPIRED) {
			this.status = Status.FAILED;
		}
	}

	public void markExpired() {
		if (status == Status.PENDING || status == Status.FAILED) {
			this.status = Status.EXPIRED;
		}
	}

	public boolean isPayable() {
		return providerOrderId != null && (status == Status.PENDING || status == Status.FAILED || status == Status.EXPIRED);
	}

	public long refundableRemainder() {
		return status == Status.PAID ? amountPaise - refundedPaise : 0;
	}

	public void addRefund(long paise) {
		require(status == Status.PAID && paise > 0 && paise <= refundableRemainder());
		this.refundedPaise += paise;
		this.refundStatus = refundedPaise == amountPaise ? RefundStatus.REFUNDED : RefundStatus.PARTIALLY_REFUNDED;
	}

	private void require(boolean ok) {
		if (!ok) {
			throw new IllegalStateException("gift offering " + id + " is " + status);
		}
	}
}
