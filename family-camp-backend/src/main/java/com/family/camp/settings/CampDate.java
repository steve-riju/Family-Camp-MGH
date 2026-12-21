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

/** Attendance day (15, 16, 17 Jan 2027). Seeded reference data; independent of nights. */
@Entity
@Immutable
@Table(name = "camp_date")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CampDate {

	@Id
	@Column(name = "camp_date")
	private LocalDate campDate;

	@Column(name = "sort_order", nullable = false)
	private byte sortOrder;

}
