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
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.Immutable;
import org.hibernate.generator.EventType;

/** Insert-only price revision of a booking; revision 1 = ORIGINAL (D9). */
@Entity
@Immutable
@Table(name = "booking_price_snapshot")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class BookingPriceSnapshot {

	public enum Reason { ORIGINAL, ADMIN_MODIFICATION }

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "booking_id", nullable = false)
	private Long bookingId;

	@Column(name = "revision_no", nullable = false)
	private int revisionNo;

	@Enumerated(EnumType.STRING)
	@Column(name = "reason_code", nullable = false)
	private Reason reasonCode;

	@Column(name = "pricing_version_id", nullable = false)
	private Long pricingVersionId;

	@Column(name = "registration_total_paise", nullable = false)
	private long registrationTotalPaise;

	@Column(name = "accommodation_gross_paise", nullable = false)
	private long accommodationGrossPaise;

	@Column(name = "accommodation_subsidy_paise", nullable = false)
	private long accommodationSubsidyPaise;

	@Column(name = "subsidy_opt_out", nullable = false)
	private boolean subsidyOptOut;

	@Column(name = "accommodation_subsidy_waived_paise", nullable = false)
	private long accommodationSubsidyWaivedPaise;

	@Column(name = "gift_paise", nullable = false)
	private long giftPaise;

	@Column(name = "payable_total_paise", nullable = false)
	private long payableTotalPaise;

	@Generated(event = EventType.INSERT)
	@Column(name = "created_at", insertable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "created_by_admin_id")
	private Long createdByAdminId;

	/** Revision 1, written at booking creation. */
	public static BookingPriceSnapshot original(Long bookingId, Long pricingVersionId, PriceTotals totals) {
		BookingPriceSnapshot s = new BookingPriceSnapshot();
		s.bookingId = bookingId;
		s.revisionNo = 1;
		s.reasonCode = Reason.ORIGINAL;
		s.pricingVersionId = pricingVersionId;
		s.registrationTotalPaise = totals.registration();
		s.accommodationGrossPaise = totals.accommodationGross();
		s.accommodationSubsidyPaise = totals.accommodationSubsidy();
		s.subsidyOptOut = totals.subsidyOptOut();
		s.accommodationSubsidyWaivedPaise = totals.subsidyWaived();
		s.giftPaise = totals.gift();
		s.payableTotalPaise = totals.payable();
		return s;
	}

	/** Revision n > 1 after an admin change (D9) or a payment-review resolution; the original is never rewritten. */
	public static BookingPriceSnapshot revision(Long bookingId, int revisionNo, Long pricingVersionId,
			PriceTotals totals, Long adminId) {
		BookingPriceSnapshot s = original(bookingId, pricingVersionId, totals);
		s.revisionNo = revisionNo;
		s.reasonCode = Reason.ADMIN_MODIFICATION;
		s.createdByAdminId = adminId;
		return s;
	}
}
