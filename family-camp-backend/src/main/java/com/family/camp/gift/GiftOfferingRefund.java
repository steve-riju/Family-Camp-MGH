package com.family.camp.gift;

import java.time.Instant;

import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

import com.family.camp.payment.RefundRecord.Method;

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

/** A refund on a standalone gift offering, paid outside the app and recorded by an admin (insert-only). */
@Entity
@Table(name = "gift_offering_refund")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class GiftOfferingRefund {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "gift_offering_id", nullable = false, updatable = false)
	private Long giftOfferingId;

	@Column(name = "amount_paise", nullable = false, updatable = false)
	private long amountPaise;

	@Column(name = "currency", nullable = false, updatable = false, columnDefinition = "char(3)")
	private String currency;

	@Enumerated(EnumType.STRING)
	@Column(name = "refund_method", nullable = false, updatable = false)
	private Method refundMethod;

	@Column(name = "external_reference", updatable = false)
	private String externalReference;

	@Column(name = "reason", nullable = false, updatable = false)
	private String reason;

	@Column(name = "recorded_by", nullable = false, updatable = false)
	private Long recordedBy;

	@Generated(event = EventType.INSERT)
	@Column(name = "created_at", insertable = false, updatable = false)
	private Instant createdAt;

	public GiftOfferingRefund(Long giftOfferingId, long amountPaise, Method refundMethod, String externalReference,
			String reason, Long recordedBy) {
		this.giftOfferingId = giftOfferingId;
		this.amountPaise = amountPaise;
		this.currency = "INR";
		this.refundMethod = refundMethod;
		this.externalReference = externalReference;
		this.reason = reason;
		this.recordedBy = recordedBy;
	}
}
