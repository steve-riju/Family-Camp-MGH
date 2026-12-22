package com.family.camp.inventory;

import java.time.LocalDate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Immutable;

/**
 * One held participant-night. night/type/pool are copies checked by two composite FKs
 * (entitlement and pool), so they are plain columns rather than JPA associations.
 */
@Entity
@Immutable
@Table(name = "accommodation_hold_item")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AccommodationHoldItem {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "hold_id", nullable = false)
	private Long holdId;

	@Column(name = "accommodation_night_id", nullable = false)
	private Long accommodationNightId;

	@Column(name = "night_date", nullable = false)
	private LocalDate nightDate;

	@Enumerated(EnumType.STRING)
	@Column(name = "accommodation_type", nullable = false)
	private AccommodationType accommodationType;

	@Enumerated(EnumType.STRING)
	@Column(name = "pool_code", nullable = false)
	private AccommodationPool poolCode;

	@Column(name = "inventory_pool_id", nullable = false)
	private Long inventoryPoolId;

	public AccommodationHoldItem(Long holdId, Long accommodationNightId, LocalDate nightDate,
			AccommodationType accommodationType, AccommodationPool poolCode, Long inventoryPoolId) {
		this.holdId = holdId;
		this.accommodationNightId = accommodationNightId;
		this.nightDate = nightDate;
		this.accommodationType = accommodationType;
		this.poolCode = poolCode;
		this.inventoryPoolId = inventoryPoolId;
	}
}
