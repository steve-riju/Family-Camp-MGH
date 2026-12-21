package com.family.camp.pricing;

import java.time.Instant;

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
 * Price set in integer paise. At most one LOCKED version (uk_pricing_single_locked on the
 * generated locked_flag column, which is intentionally not mapped). The lock is permanent.
 */
@Entity
@Table(name = "pricing_version")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class PricingVersion {

	public enum Status { DRAFT, LOCKED }

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "version_label", nullable = false)
	private String versionLabel;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private Status status;

	@Column(name = "child_max_age", nullable = false)
	private byte childMaxAge;

	@Column(name = "adult_registration_fee_paise", nullable = false)
	private long adultRegistrationFeePaise;

	@Column(name = "child_registration_fee_paise", nullable = false)
	private long childRegistrationFeePaise;

	@Column(name = "bed_gross_per_night_paise", nullable = false)
	private long bedGrossPerNightPaise;

	@Column(name = "bed_subsidy_per_night_paise", nullable = false)
	private long bedSubsidyPerNightPaise;

	@Column(name = "mat_gross_per_night_paise", nullable = false)
	private long matGrossPerNightPaise;

	@Column(name = "mat_subsidy_per_night_paise", nullable = false)
	private long matSubsidyPerNightPaise;

	@Column(name = "locked_at")
	private Instant lockedAt;

	@Column(name = "locked_by")
	private Long lockedBy;

	@Generated(event = EventType.INSERT)
	@Column(name = "created_at", insertable = false, updatable = false)
	private Instant createdAt;

	@Generated(event = { EventType.INSERT, EventType.UPDATE })
	@Column(name = "updated_at", insertable = false, updatable = false)
	private Instant updatedAt;

	@Version
	@Column(name = "version", nullable = false)
	private int version;

}
