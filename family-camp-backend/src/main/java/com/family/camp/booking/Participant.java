package com.family.camp.booking;

import java.time.Instant;

import com.family.camp.inventory.AccommodationType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

/**
 * Participant of a booking. accommodation_type NULL = no accommodation (D8). mat_dormitory is
 * set iff type is MAT; adults must use their own gender, children may choose (A3).
 */
@Entity
@Table(name = "participant")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Participant {

	public enum Status { ACTIVE, CANCELLED }

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "booking_id", nullable = false, updatable = false)
	private Booking booking;

	@Column(name = "sort_order", nullable = false)
	private short sortOrder;

	@Column(name = "full_name", nullable = false)
	private String fullName;

	@Column(name = "entered_age", nullable = false)
	private short enteredAge;

	@Enumerated(EnumType.STRING)
	@Column(name = "age_category", nullable = false)
	private AgeCategory ageCategory;

	@Enumerated(EnumType.STRING)
	@Column(name = "gender", nullable = false)
	private Gender gender;

	@Column(name = "church_name", nullable = false)
	private String churchName;

	@Column(name = "place", nullable = false)
	private String place;

	@Enumerated(EnumType.STRING)
	@Column(name = "accommodation_type")
	private AccommodationType accommodationType;

	@Enumerated(EnumType.STRING)
	@Column(name = "mat_dormitory")
	private Gender matDormitory;

	@Column(name = "accommodation_preference")
	private String accommodationPreference;

	@Enumerated(EnumType.STRING)
	@Column(name = "participant_status", nullable = false)
	private Status participantStatus;

	@Generated(event = EventType.INSERT)
	@Column(name = "created_at", insertable = false, updatable = false)
	private Instant createdAt;

	@Generated(event = { EventType.INSERT, EventType.UPDATE })
	@Column(name = "updated_at", insertable = false, updatable = false)
	private Instant updatedAt;

	@Column(name = "cancelled_at")
	private Instant cancelledAt;

	@Version
	@Column(name = "version", nullable = false)
	private int version;

	public Participant(Booking booking, short sortOrder, String fullName, short enteredAge, AgeCategory ageCategory,
			Gender gender, String churchName, String place, AccommodationType accommodationType, Gender matDormitory,
			String accommodationPreference) {
		this.booking = booking;
		this.sortOrder = sortOrder;
		this.fullName = fullName;
		this.enteredAge = enteredAge;
		this.ageCategory = ageCategory;
		this.gender = gender;
		this.churchName = churchName;
		this.place = place;
		this.accommodationType = accommodationType;
		this.matDormitory = matDormitory;
		this.accommodationPreference = accommodationPreference;
		this.participantStatus = Status.ACTIVE;
	}

	/** Accommodation removed (e.g. confirmed without accommodation after a late payment). */
	public void dropAccommodation() {
		this.accommodationType = null;
		this.matDormitory = null;
	}

	/** D9 admin correction; identity (id, booking, sort order) never changes. */
	public void update(String fullName, short enteredAge, AgeCategory ageCategory, Gender gender, String churchName,
			String place, AccommodationType accommodationType, Gender matDormitory, String accommodationPreference) {
		this.fullName = fullName;
		this.enteredAge = enteredAge;
		this.ageCategory = ageCategory;
		this.gender = gender;
		this.churchName = churchName;
		this.place = place;
		this.accommodationType = accommodationType;
		this.matDormitory = matDormitory;
		this.accommodationPreference = accommodationPreference;
	}

	public boolean isActive() {
		return participantStatus == Status.ACTIVE;
	}

	/** Admin cancellation (docs/05 §9); the row is kept for history. */
	public void cancel(Instant now) {
		this.participantStatus = Status.CANCELLED;
		this.cancelledAt = now;
	}
}
