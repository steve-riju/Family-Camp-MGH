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

	/** V13: the booking chose to pay the full accommodation amount without the MGH subsidy. */
	@Column(name = "subsidy_opt_out", nullable = false)
	private boolean subsidyOptOut;

	/** V13: subsidy that would have applied but was waived by {@link #subsidyOptOut}. */
	@Column(name = "accommodation_subsidy_waived_paise", nullable = false)
	private long accommodationSubsidyWaivedPaise;

	/** V13: voluntary gift offering (0 = none). Part of the payable total; never refunded on cancellation. */
	@Column(name = "gift_paise", nullable = false)
	private long giftPaise;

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

	public Booking(String publicReference, String primaryMobile, String additionalMobile, String email,
			String preferredLanguage, Long pricingVersionId, PriceTotals totals, String termsVersion, Instant termsAcceptedAt) {
		this.publicReference = publicReference;
		this.primaryMobile = primaryMobile;
		this.additionalMobile = additionalMobile;
		this.email = email;
		this.preferredLanguage = preferredLanguage;
		this.bookingStatus = Status.PENDING_PAYMENT;
		this.paymentStatus = PaymentStatus.NOT_INITIATED;
		this.pricingVersionId = pricingVersionId;
		this.currentPriceRevision = 1;
		setTotals(totals);
		this.termsVersion = termsVersion;
		this.termsAcceptedAt = termsAcceptedAt;
	}

	/** A payment order exists for the latest attempt (docs/17 §3.5 rule 5). */
	public void markPaymentPending() {
		if (paymentStatus == PaymentStatus.NOT_INITIATED || paymentStatus == PaymentStatus.FAILED) {
			this.paymentStatus = PaymentStatus.PENDING;
		}
	}

	/** The latest attempt failed; the booking stays PENDING_PAYMENT and may be retried. */
	public void markPaymentFailed() {
		if (bookingStatus == Status.PENDING_PAYMENT && paymentStatus != PaymentStatus.PAID) {
			this.paymentStatus = PaymentStatus.FAILED;
		}
	}

	public void confirm(Instant now) {
		this.bookingStatus = Status.CONFIRMED;
		this.paymentStatus = PaymentStatus.PAID;
		this.confirmedAt = now;
	}

	/** Paid, but accommodation could not be re-reserved (D10, A9b). */
	public void markPaymentReview() {
		this.bookingStatus = Status.PAYMENT_REVIEW;
		this.paymentStatus = PaymentStatus.PAID;
	}

	public boolean isPendingPayment() {
		return bookingStatus == Status.PENDING_PAYMENT;
	}

	/** Points the booking at a new price revision (the snapshot rows are written separately). */
	public void applyRevision(int revision, PriceTotals totals) {
		this.currentPriceRevision = revision;
		setTotals(totals);
	}

	/** The money of the current revision as one value. */
	public PriceTotals totals() {
		return new PriceTotals(registrationTotalPaise, accommodationGrossPaise, accommodationSubsidyPaise, subsidyOptOut,
				accommodationSubsidyWaivedPaise, giftPaise);
	}

	private void setTotals(PriceTotals t) {
		this.registrationTotalPaise = t.registration();
		this.accommodationGrossPaise = t.accommodationGross();
		this.accommodationSubsidyPaise = t.accommodationSubsidy();
		this.subsidyOptOut = t.subsidyOptOut();
		this.accommodationSubsidyWaivedPaise = t.subsidyWaived();
		this.giftPaise = t.gift();
		this.payableTotalPaise = t.payable();
	}

	public void cancel(Instant now) {
		this.bookingStatus = Status.CANCELLED;
		this.cancelledAt = now;
	}

	public void markRefunded(boolean full) {
		this.paymentStatus = full ? PaymentStatus.REFUNDED : PaymentStatus.PARTIALLY_REFUNDED;
	}

	/** D9 admin correction of the booking contact (already normalised and validated). */
	public void updateContact(String primaryMobile, String additionalMobile, String email) {
		this.primaryMobile = primaryMobile;
		this.additionalMobile = additionalMobile;
		this.email = email;
	}
}
