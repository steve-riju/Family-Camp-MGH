package com.family.camp.booking;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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

/** D6: an admin marked two suspected participants as different people (insert-only, audited). */
@Entity
@Immutable
@Table(name = "duplicate_dismissal")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class DuplicateDismissal {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "participant_low_id", nullable = false)
	private Long participantLowId;

	@Column(name = "participant_high_id", nullable = false)
	private Long participantHighId;

	@Column(name = "reason", nullable = false)
	private String reason;

	@Column(name = "dismissed_by", nullable = false)
	private Long dismissedBy;

	@Generated(event = EventType.INSERT)
	@Column(name = "dismissed_at", insertable = false, updatable = false)
	private Instant dismissedAt;

	public DuplicateDismissal(long participantA, long participantB, String reason, Long dismissedBy) {
		this.participantLowId = Math.min(participantA, participantB);
		this.participantHighId = Math.max(participantA, participantB);
		this.reason = reason;
		this.dismissedBy = dismissedBy;
	}
}
