package com.family.camp.allocation;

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
 * Manual room allocation per participant per night, with full history (D11).
 * (accommodation_night_id, participant_id, night_date, accommodation_type, pool_code) is one
 * composite FK to the immutable entitlement row, so these are plain, non-updatable columns.
 */
@Entity
@Table(name = "room_allocation")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class RoomAllocation {

	public enum Status { ACTIVE, RELEASED }

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "accommodation_night_id", nullable = false, updatable = false)
	private Long accommodationNightId;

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

	@Column(name = "room_id", nullable = false, updatable = false)
	private Long roomId;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private Status status;

	@Column(name = "assigned_by", nullable = false, updatable = false)
	private Long assignedBy;

	@Generated(event = EventType.INSERT)
	@Column(name = "assigned_at", insertable = false, updatable = false)
	private Instant assignedAt;

	@Column(name = "assignment_note")
	private String assignmentNote;

	@Column(name = "released_by")
	private Long releasedBy;

	@Column(name = "released_at")
	private Instant releasedAt;

	@Column(name = "release_reason")
	private String releaseReason;

	@Column(name = "replaced_by_allocation_id")
	private Long replacedByAllocationId;

	@Version
	@Column(name = "version", nullable = false)
	private int version;

	public RoomAllocation(Long accommodationNightId, Long participantId, LocalDate nightDate,
			AccommodationType accommodationType, AccommodationPool poolCode, Long roomId, Long assignedBy, String note) {
		this.accommodationNightId = accommodationNightId;
		this.participantId = participantId;
		this.nightDate = nightDate;
		this.accommodationType = accommodationType;
		this.poolCode = poolCode;
		this.roomId = roomId;
		this.assignedBy = assignedBy;
		this.assignmentNote = note;
		this.status = Status.ACTIVE;
	}

	public boolean isActive() {
		return status == Status.ACTIVE;
	}

	/** Released (removed or replaced); the row stays as history. */
	public void release(Long adminId, Instant now, String reason, Long replacedBy) {
		if (status != Status.ACTIVE) {
			throw new IllegalStateException("allocation " + id + " is already released");
		}
		this.status = Status.RELEASED;
		this.releasedBy = adminId;
		this.releasedAt = now;
		this.releaseReason = reason;
		this.replacedByAllocationId = replacedBy;
	}

	/** Reassignment chain: points the released row at its replacement. */
	public void linkReplacement(Long replacementId) {
		if (status != Status.RELEASED || replacedByAllocationId != null) {
			throw new IllegalStateException("allocation " + id + " cannot be linked");
		}
		this.replacedByAllocationId = replacementId;
	}
}
