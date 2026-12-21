package com.family.camp.audit;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.family.camp.security.HashingService;

/** Records security events with HMAC-hashed client IP and subject (never raw values). */
@Service
public class SecurityEventService {

    private final SecurityEventRepository repository;
    private final HashingService hashing;

    public SecurityEventService(SecurityEventRepository repository, HashingService hashing) {
        this.repository = repository;
        this.hashing = hashing;
    }

    @Transactional(propagation = Propagation.REQUIRED)
    public void record(SecurityEvent.Type type, String subject, String detail) {
        repository.save(new SecurityEvent(type, hashing.hash(ClientIp.current()), hashing.hash(subject), detail));
    }
}
