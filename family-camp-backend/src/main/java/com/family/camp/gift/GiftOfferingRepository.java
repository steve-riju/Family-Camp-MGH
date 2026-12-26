package com.family.camp.gift;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface GiftOfferingRepository extends JpaRepository<GiftOffering, Long> {

    @Query("select g.id from GiftOffering g where g.providerOrderId = :providerOrderId")
    Optional<Long> findIdByProviderOrderId(String providerOrderId);

    @Query("select g.id from GiftOffering g where g.idempotencyKey = :key")
    Optional<Long> findIdByIdempotencyKey(String key);

    @Query("select g.id from GiftOffering g where g.receiptNumber = :receiptNumber")
    Optional<Long> findIdByReceiptNumber(String receiptNumber);

    boolean existsByReceiptNumber(String receiptNumber);

    /** Reconciliation candidates: unpaid offerings with an order, created in the given window. */
    @Query("""
            select g.id from GiftOffering g
             where g.status in (com.family.camp.gift.GiftOffering.Status.PENDING,
                                com.family.camp.gift.GiftOffering.Status.FAILED)
               and g.createdAt < :olderThan
             order by g.createdAt""")
    List<Long> findOpenIds(Instant olderThan, Pageable page);
}
