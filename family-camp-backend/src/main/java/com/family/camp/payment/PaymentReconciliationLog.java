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

/** One row per reconciliation check of a payment order (insert-only). */
@Entity
@Immutable
@Table(name = "payment_reconciliation_log")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PaymentReconciliationLog {

	public enum TriggeredBy { SCHEDULER, ADMIN }

	public enum Outcome { NO_CHANGE, UPDATED, EXCEPTION_RAISED, PROVIDER_ERROR }

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "payment_order_id", nullable = false)
	private Long paymentOrderId;

	@Enumerated(EnumType.STRING)
	@Column(name = "triggered_by", nullable = false)
	private TriggeredBy triggeredBy;

	@Column(name = "admin_user_id")
	private Long adminUserId;

	@Generated(event = EventType.INSERT)
	@Column(name = "checked_at", insertable = false, updatable = false)
	private Instant checkedAt;

	@Column(name = "provider_status")
	private String providerStatus;

	@Column(name = "local_status_before", nullable = false)
	private String localStatusBefore;

	@Column(name = "local_status_after", nullable = false)
	private String localStatusAfter;

	@Enumerated(EnumType.STRING)
	@Column(name = "outcome", nullable = false)
	private Outcome outcome;

	@Column(name = "note")
	private String note;

	public PaymentReconciliationLog(Long paymentOrderId, TriggeredBy triggeredBy, String providerStatus,
			String localStatusBefore, String localStatusAfter, Outcome outcome, String note) {
		this.paymentOrderId = paymentOrderId;
		this.triggeredBy = triggeredBy;
		this.providerStatus = providerStatus;
		this.localStatusBefore = localStatusBefore;
		this.localStatusAfter = localStatusAfter;
		this.outcome = outcome;
		this.note = note == null || note.length() <= 500 ? note : note.substring(0, 500);
	}
}
