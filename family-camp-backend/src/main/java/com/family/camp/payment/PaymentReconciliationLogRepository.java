package com.family.camp.payment;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PaymentReconciliationLogRepository extends JpaRepository<PaymentReconciliationLog, Long> {
}
