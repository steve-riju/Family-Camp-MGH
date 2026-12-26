package com.family.camp.gift;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;

public interface GiftOfferingRefundRepository extends JpaRepository<GiftOfferingRefund, Long> {

    List<GiftOfferingRefund> findByGiftOfferingIdOrderByIdAsc(Long giftOfferingId);
}
