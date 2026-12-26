package com.family.camp.booking;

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
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/** Per-participant charge within one snapshot revision (insert-only). */
@Entity
@Immutable
@Table(name = "participant_charge")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ParticipantCharge {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "snapshot_id", nullable = false)
	private BookingPriceSnapshot snapshot;

	@Column(name = "participant_id", nullable = false)
	private Long participantId;

	@Column(name = "entered_age", nullable = false)
	private short enteredAge;

	@Enumerated(EnumType.STRING)
	@Column(name = "age_category", nullable = false)
	private AgeCategory ageCategory;

	@Enumerated(EnumType.STRING)
	@Column(name = "accommodation_type")
	private AccommodationType accommodationType;

	@Column(name = "night_count", nullable = false)
	private byte nightCount;

	@Column(name = "registration_fee_paise", nullable = false)
	private long registrationFeePaise;

	@Column(name = "accommodation_gross_paise", nullable = false)
	private long accommodationGrossPaise;

	@Column(name = "accommodation_subsidy_paise", nullable = false)
	private long accommodationSubsidyPaise;

	/** V13: subsidy waived because the booking chose to pay the full accommodation amount. */
	@Column(name = "accommodation_subsidy_waived_paise", nullable = false)
	private long accommodationSubsidyWaivedPaise;

	@Column(name = "accommodation_net_paise", nullable = false)
	private long accommodationNetPaise;

	@Column(name = "participant_payable_paise", nullable = false)
	private long participantPayablePaise;

	public ParticipantCharge(BookingPriceSnapshot snapshot, Long participantId, short enteredAge, AgeCategory ageCategory,
			AccommodationType accommodationType, int nightCount, long registrationFeePaise, long accommodationGrossPaise,
			long accommodationSubsidyPaise, long accommodationSubsidyWaivedPaise) {
		this.snapshot = snapshot;
		this.participantId = participantId;
		this.enteredAge = enteredAge;
		this.ageCategory = ageCategory;
		this.accommodationType = accommodationType;
		this.nightCount = (byte) nightCount;
		this.registrationFeePaise = registrationFeePaise;
		this.accommodationGrossPaise = accommodationGrossPaise;
		this.accommodationSubsidyPaise = accommodationSubsidyPaise;
		this.accommodationSubsidyWaivedPaise = accommodationSubsidyWaivedPaise;
		this.accommodationNetPaise = accommodationGrossPaise - accommodationSubsidyPaise;
		this.participantPayablePaise = registrationFeePaise + this.accommodationNetPaise;
	}
}
