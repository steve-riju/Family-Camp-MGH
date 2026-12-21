package com.family.camp.booking;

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
 * Booking aggregate root; its row is the aggregate lock for every booking-owned change
 * (docs/17 §7.1 L2). booking_status and payment_status are independent. Only CONFIRMED and
 * PAYMENT_REVIEW bookings are registrations (A8).
 */
@Entity
@Table(name = "booking")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Booking {

	public enum Status { PENDING_PAYMENT, CONFIRMED, PAYMENT_REVIEW, CANCELLED }

	public enum PaymentStatus { NOT_INITIATED, PENDING, PAID, FAILED, PARTIALLY_REFUNDED, REFUNDED }

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "public_reference", nullable = false, updatable = false)
	private String publicReference;

	@Column(name = "primary_mobile", nullable = false)
	private String primaryMobile;

	@Column(name = "additional_mobile")
	private String additionalMobile;

	@Column(name = "email")
	private String email;

	@Column(name = "preferred_language", nullable = false, columnDefinition = "char(2)")
	private String preferredLanguage;

	@Enumerated(EnumType.STRING)
	@Column(name = "booking_status", nullable = false)
	private Status bookingStatus;

	@Enumerated(EnumType.STRING)
	@Column(name = "payment_status", nullable = false)
	private PaymentStatus paymentStatus;

	@Column(name = "pricing_version_id", nullable = false, updatable = false)
	private Long pricingVersionId;

	@Column(name = "current_price_revision", nullable = false)
	private int currentPriceRevision;

	@Column(name = "registration_total_paise", nullable = false)
	private long registrationTotalPaise;

	@Column(name = "accommodation_gross_paise", nullable = false)
	private long accommodationGrossPaise;

	@Column(name = "accommodation_subsidy_paise", nullable = false)
	private long accommodationSubsidyPaise;

	@Column(name = "payable_total_paise", nullable = false)
	private long payableTotalPaise;

	@Column(name = "terms_version", nullable = false)
	private String termsVersion;

	@Column(name = "terms_accepted_at", nullable = false)
	private Instant termsAcceptedAt;

	@Generated(event = EventType.INSERT)
	@Column(name = "created_at", insertable = false, updatable = false)
	private Instant createdAt;

	@Generated(event = { EventType.INSERT, EventType.UPDATE })
	@Column(name = "updated_at", insertable = false, updatable = false)
	private Instant updatedAt;

	@Column(name = "confirmed_at")
	private Instant confirmedAt;

	@Column(name = "cancelled_at")
	private Instant cancelledAt;

	@Version
	@Column(name = "version", nullable = false)
	private int version;

}
