package com.family.camp.booking;

import java.time.Instant;
import java.time.LocalDate;

import com.family.camp.inventory.AccommodationPool;
import com.family.camp.inventory.AccommodationType;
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
 * Per-night accommodation entitlement. Identity (participant, night, type, pool) is immutable:
 * a change cancels this row and inserts a new one (docs/17 §3.4). Hold items and allocations
 * reference it through composite FKs. live_flag (generated) is intentionally not mapped.
 */
@Entity
@Table(name = "participant_accommodation_night")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ParticipantAccommodationNight {

	public enum Status { PENDING, CONFIRMED, PAYMENT_REVIEW, CANCELLED }

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "participant_id", nullable = false, updatable = false)
	private Long participantId;

	@Column(name = "night_date", nullable = false, updatable = false)
	private LocalDate nightDate;

	@Enumerated(EnumType.STRING)
	@Column(name = "accommodation_type", nullable = false, updatable = false)
	private AccommodationType accommodationType;

	@Enumerated(EnumType.STRING)
	@Column(name = "pool_code", nullable = false, updatable = false)
	private AccommodationPool poolCode;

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

	public ParticipantAccommodationNight(Long participantId, LocalDate nightDate, AccommodationType accommodationType,
			AccommodationPool poolCode) {
		this.participantId = participantId;
		this.nightDate = nightDate;
		this.accommodationType = accommodationType;
		this.poolCode = poolCode;
		this.status = Status.PENDING;
	}

	/** PENDING → CONFIRMED or PAYMENT_REVIEW (docs/17 §3.4); the caller holds the booking lock. */
	public void settle(Status next) {
		if (status != Status.PENDING || (next != Status.CONFIRMED && next != Status.PAYMENT_REVIEW)) {
			throw new IllegalStateException("night " + id + " cannot move from " + status + " to " + next);
		}
		this.status = next;
	}

	/** Payment-review resolution: CONFIRMED when re-reserved, CANCELLED when not provided (docs/17 §3.4). */
	public void resolveReview(Status next) {
		if (status != Status.PAYMENT_REVIEW || (next != Status.CONFIRMED && next != Status.CANCELLED)) {
			throw new IllegalStateException("night " + id + " cannot move from " + status + " to " + next);
		}
		this.status = next;
	}

	/** Admin edit or cancellation (docs/17 §3.4): CONFIRMED → CANCELLED; the caller releases the counter. */
	public void cancelByAdmin() {
		if (status != Status.CONFIRMED) {
			throw new IllegalStateException("night " + id + " cannot be cancelled from " + status);
		}
		this.status = Status.CANCELLED;
	}
}
