package com.family.camp.payment;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface PaymentTransactionRepository extends JpaRepository<PaymentTransaction, Long> {

    @Query("select t.id from PaymentTransaction t where t.providerPaymentId = :providerPaymentId")
    Optional<Long> findIdByProviderPaymentId(String providerPaymentId);
}
