package com.family.camp.gift;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface GiftOfferingPaymentRepository extends JpaRepository<GiftOfferingPayment, Long> {

    @Query("select p.id from GiftOfferingPayment p where p.providerPaymentId = :providerPaymentId")
    Optional<Long> findIdByProviderPaymentId(String providerPaymentId);

    List<GiftOfferingPayment> findByGiftOfferingIdOrderByIdAsc(Long giftOfferingId);
}
