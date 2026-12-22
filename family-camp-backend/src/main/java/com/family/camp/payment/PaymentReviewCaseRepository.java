package com.family.camp.payment;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PaymentReviewCaseRepository extends JpaRepository<PaymentReviewCase, Long> {

    List<PaymentReviewCase> findByBookingId(Long bookingId);
}
