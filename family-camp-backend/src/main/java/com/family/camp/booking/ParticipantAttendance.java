package com.family.camp.booking;

import java.io.Serializable;
import java.time.LocalDate;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.EqualsAndHashCode;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/** Attendance day of a participant; composite primary key (participant_id, camp_date). */
@Entity
@Immutable
@Table(name = "participant_attendance")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ParticipantAttendance {

	@EmbeddedId
	private Key id;

	public ParticipantAttendance(Long participantId, LocalDate campDate) {
		this.id = new Key(participantId, campDate);
	}

	@Embeddable
	@Getter
	@EqualsAndHashCode
	@NoArgsConstructor(access = AccessLevel.PROTECTED)
	public static class Key implements Serializable {

		@Column(name = "participant_id", nullable = false)
		private Long participantId;

		@Column(name = "camp_date", nullable = false)
		private LocalDate campDate;

		public Key(Long participantId, LocalDate campDate) {
			this.participantId = participantId;
			this.campDate = campDate;
		}

	}

}
