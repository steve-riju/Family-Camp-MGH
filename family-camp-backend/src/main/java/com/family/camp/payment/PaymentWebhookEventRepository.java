package com.family.camp.payment;

import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PaymentWebhookEventRepository extends JpaRepository<PaymentWebhookEvent, Long> {

    /** Valid events only: the unique dedupe key ignores rejected rows (docs/17 §7.7). */
    Optional<PaymentWebhookEvent> findByProviderEventIdAndSignatureValidTrue(String providerEventId);
}
