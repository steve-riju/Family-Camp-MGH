package com.family.camp.booking;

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
 * Admin change with financial difference (D9). difference_paise is a MySQL generated column;
 * ck_modification_settlement_rule forbids a non-zero difference marked NOT_REQUIRED.
 */
@Entity
@Table(name = "booking_modification")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class BookingModification {

	public enum Type { EDIT, CANCEL_PARTICIPANTS, CANCEL_BOOKING, PAYMENT_REVIEW_RESOLUTION }

	public enum SettlementStatus { NOT_REQUIRED, PENDING_COLLECTION, PENDING_REFUND, SETTLED, WAIVED }

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "booking_id", nullable = false, updatable = false)
	private Long bookingId;

	@Enumerated(EnumType.STRING)
	@Column(name = "modification_type", nullable = false, updatable = false)
	private Type modificationType;

	@Column(name = "reason", nullable = false, updatable = false)
	private String reason;

	@Column(name = "previous_revision_no", nullable = false, updatable = false)
	private int previousRevisionNo;

	@Column(name = "new_revision_no", updatable = false)
	private Integer newRevisionNo;

	@Column(name = "previous_payable_paise", nullable = false, updatable = false)
	private long previousPayablePaise;

	@Column(name = "revised_payable_paise", nullable = false, updatable = false)
	private long revisedPayablePaise;

	@Generated(event = EventType.INSERT)
	@Column(name = "difference_paise", insertable = false, updatable = false)
	private long differencePaise;

	@Enumerated(EnumType.STRING)
	@Column(name = "settlement_status", nullable = false)
	private SettlementStatus settlementStatus;

	@Column(name = "settled_at")
	private Instant settledAt;

	@Column(name = "settled_by")
	private Long settledBy;

	@Column(name = "settlement_note")
	private String settlementNote;

	@Column(name = "modified_by", nullable = false, updatable = false)
	private Long modifiedBy;

	@Generated(event = EventType.INSERT)
	@Column(name = "created_at", insertable = false, updatable = false)
	private Instant createdAt;

	@Version
	@Column(name = "version", nullable = false)
	private int version;


	public BookingModification(Long bookingId, Type type, String reason, int previousRevisionNo, Integer newRevisionNo,
			long previousPayablePaise, long revisedPayablePaise, SettlementStatus settlementStatus, Long modifiedBy) {
		this.bookingId = bookingId;
		this.modificationType = type;
		this.reason = reason;
		this.previousRevisionNo = previousRevisionNo;
		this.newRevisionNo = newRevisionNo;
		this.previousPayablePaise = previousPayablePaise;
		this.revisedPayablePaise = revisedPayablePaise;
		this.settlementStatus = settlementStatus;
		this.modifiedBy = modifiedBy;
	}

	public void settle(Long adminId, Instant now, String note) {
		this.settlementStatus = SettlementStatus.SETTLED;
		this.settledBy = adminId;
		this.settledAt = now;
		this.settlementNote = note;
	}

	public boolean isPending() {
		return settlementStatus == SettlementStatus.PENDING_COLLECTION || settlementStatus == SettlementStatus.PENDING_REFUND;
	}

	/** The admin decided the remaining difference will not be collected or refunded (reason kept). */
	public void waive(Long adminId, Instant now, String note) {
		if (!isPending()) {
			throw new IllegalStateException("modification " + id + " is not pending");
		}
		this.settlementStatus = SettlementStatus.WAIVED;
		this.settledBy = adminId;
		this.settledAt = now;
		this.settlementNote = note;
	}
}
