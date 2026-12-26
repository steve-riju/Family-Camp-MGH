package com.family.camp.booking;

import java.time.LocalDate;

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

/** Itemised line: one REGISTRATION line plus one ACCOMMODATION line per night (insert-only). */
@Entity
@Immutable
@Table(name = "charge_line")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ChargeLine {

	public enum LineType { REGISTRATION, ACCOMMODATION }

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "participant_charge_id", nullable = false)
	private ParticipantCharge participantCharge;

	@Enumerated(EnumType.STRING)
	@Column(name = "line_type", nullable = false)
	private LineType lineType;

	@Column(name = "night_date")
	private LocalDate nightDate;

	@Enumerated(EnumType.STRING)
	@Column(name = "accommodation_type")
	private AccommodationType accommodationType;

	@Column(name = "gross_paise", nullable = false)
	private long grossPaise;

	@Column(name = "subsidy_paise", nullable = false)
	private long subsidyPaise;

	/** V13: subsidy of this night waived by the booking's full-payment choice (subsidy_paise is then 0). */
	@Column(name = "subsidy_waived_paise", nullable = false)
	private long subsidyWaivedPaise;

	@Column(name = "net_paise", nullable = false)
	private long netPaise;

	public ChargeLine(ParticipantCharge participantCharge, LineType lineType, LocalDate nightDate,
			AccommodationType accommodationType, long grossPaise, long subsidyPaise, long subsidyWaivedPaise) {
		this.participantCharge = participantCharge;
		this.lineType = lineType;
		this.nightDate = nightDate;
		this.accommodationType = accommodationType;
		this.grossPaise = grossPaise;
		this.subsidyPaise = subsidyPaise;
		this.subsidyWaivedPaise = subsidyWaivedPaise;
		this.netPaise = grossPaise - subsidyPaise;
	}
}
