package com.family.camp.common.persistence;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

/**
 * SELECT ... FOR UPDATE helpers (docs/17 §7.1). {@code refresh} re-reads the row under the lock even when the
 * persistence context already holds it. Callers follow the global lock order:
 * booking → payment_order → payment_transaction → accommodation_hold → room → inventory_pool (ids ascending).
 */
@Component
public class RowLocks {

    private final EntityManager em;

    public RowLocks(EntityManager em) {
        this.em = em;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public <T> T lock(Class<T> type, Long id) {
        T entity = em.find(type, id);
        if (entity == null) {
            throw new IllegalStateException(type.getSimpleName() + " " + id + " not found");
        }
        em.refresh(entity, LockModeType.PESSIMISTIC_WRITE);
        return entity;
    }

    /** Locks rows one by one in ascending id order. */
    @Transactional(propagation = Propagation.MANDATORY)
    public <T> List<T> lockAll(Class<T> type, Collection<Long> ids) {
        List<T> locked = new ArrayList<>();
        ids.stream().distinct().sorted().forEach(id -> locked.add(lock(type, id)));
        return locked;
    }

    /** Booking lock that never waits (hold expiry worker, docs/17 §7.2). False = busy, retry later. */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean tryLockBooking(Long bookingId) {
        return !em.createNativeQuery("SELECT id FROM booking WHERE id = ? FOR UPDATE SKIP LOCKED")
                .setParameter(1, bookingId).getResultList().isEmpty();
    }
}
