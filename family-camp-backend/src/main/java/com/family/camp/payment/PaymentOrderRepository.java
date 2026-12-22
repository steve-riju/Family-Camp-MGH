package com.family.camp.payment;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface PaymentOrderRepository extends JpaRepository<PaymentOrder, Long> {

    @Query("select o.id from PaymentOrder o where o.providerOrderId = :providerOrderId")
    Optional<Long> findIdByProviderOrderId(String providerOrderId);

    @Query("select o.bookingId from PaymentOrder o where o.id = :id")
    Optional<Long> findBookingId(Long id);

    @Query("select coalesce(max(o.attemptNo), 0) from PaymentOrder o where o.bookingId = :bookingId")
    int maxAttemptNo(Long bookingId);

    Optional<PaymentOrder> findTopByBookingIdOrderByAttemptNoDesc(Long bookingId);

    /** Reconciliation candidates (docs/17 §7.7): open orders in the given age window. */
    @Query("""
            select o.id from PaymentOrder o
             where o.status in (com.family.camp.payment.PaymentOrder.Status.CREATED,
                                com.family.camp.payment.PaymentOrder.Status.ATTEMPTED)
               and o.createdAt < :olderThan and o.createdAt > :newerThan
             order by o.createdAt""")
    List<Long> findOpenOrderIds(Instant olderThan, Instant newerThan, Pageable page);
}
