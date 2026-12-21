package com.family.camp.settings;

import java.time.LocalDate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/** Accommodation night (15, 16 Jan 2027). Seeded reference data; independent of attendance days. */
@Entity
@Immutable
@Table(name = "camp_night")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CampNight {

	@Id
	@Column(name = "night_date")
	private LocalDate nightDate;

	@Column(name = "sort_order", nullable = false)
	private byte sortOrder;

}
