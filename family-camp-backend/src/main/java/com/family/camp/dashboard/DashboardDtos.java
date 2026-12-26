package com.family.camp.dashboard;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

/**
 * GET /api/v1/admin/dashboard/summary (docs/06 §3, docs/12 §2). Money is integer paise.
 * Registrations follow A8: only CONFIRMED and PAYMENT_REVIEW bookings count; unpaid checkouts are reported
 * separately and never added to any registration total.
 */
public final class DashboardDtos {

    private DashboardDtos() {
    }

    public record DashboardSummary(
            OffsetDateTime generatedAt,
            Registrations registrations,
            List<AttendanceDay> attendance,
            List<PoolNight> accommodation,
            Money money,
            Payments payments,
            Exceptions exceptions,
            List<RecentNotification> recentNotifications) {
    }

    /** Participants are ACTIVE participants of CONFIRMED + PAYMENT_REVIEW bookings. */
    public record Registrations(
            long registrations,
            long confirmedBookings,
            long paymentReviewBookings,
            long cancelledBookings,
            long participants,
            long adults,
            long children,
            long unpaidCheckouts) {
    }

    /** Participant-date selections (not bookings); under-review participants shown separately. */
    public record AttendanceDay(LocalDate date, long confirmed, long adults, long children, long underReview) {
    }

    /**
     * One inventory pool for one night. {@code requestedConfirmed}/{@code requestedUnderReview} are paid demand;
     * {@code paidUnallocated} and {@code allocated} come from the pool counters.
     */
    public record PoolNight(
            LocalDate night,
            String type,
            String pool,
            int total,
            int held,
            int paidUnallocated,
            int allocated,
            int available,
            long requestedConfirmed,
            long requestedUnderReview,
            boolean consistent) {
    }

    /** Charge totals of CONFIRMED bookings (current price revision) plus cash movement across all bookings. */
    public record Money(
            long registrationFees,
            long accommodationGross,
            long accommodationSubsidy,
            long payable,
            long verifiedCollections,
            long manualCollections,
            long refundsProcessed,
            long refundsPending,
            long netCollections,
            /** V13: CONFIRMED bookings that chose the full accommodation amount, and the subsidy they waived. */
            long fullPaymentBookings,
            long subsidyWaived,
            /** V13: gift offerings of paid bookings (never unpaid ones); never refunded, so cancelled ones count. */
            long giftOfferings,
            /** V14 standalone gift offerings (no booking): verified successful count and amount net of refunds. Kept
             * separate from booking money; netCollections does not include them. */
            long standaloneGiftCount,
            long standaloneGiftNet) {
    }

    /** Razorpay payment attempts by provider status. */
    public record Payments(long capturedCount, long failedCount, long inProgressCount) {
    }

    public record Exceptions(
            long openPaymentReviews,
            long openNotifications,
            long criticalNotifications,
            long staleUnpaidCheckouts,
            long webhookFailures,
            long emailFailures,
            long emailsQueued,
            long inventoryDiscrepancies,
            long integrityIssues,
            long refundsPending) {
    }

    public record RecentNotification(
            long id,
            String type,
            String severity,
            String title,
            String status,
            String bookingReference,
            OffsetDateTime createdAt) {
    }
}
