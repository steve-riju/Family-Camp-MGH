package com.family.camp.audit;

import java.util.Map;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.family.camp.common.web.RequestIdFilter;
import com.family.camp.security.AdminPrincipal;
import com.family.camp.security.CurrentAdmin;
import com.family.camp.security.HashingService;

import tools.jackson.databind.ObjectMapper;

/**
 * Writes audit_log rows in the SAME transaction as the business change (MANDATORY), so a change and
 * its audit record commit or roll back together. Callers pass only safe values: never passwords,
 * hashes, secrets or unnecessary personal data.
 */
@Service
public class AuditService {

    private final AuditLogRepository repository;
    private final ObjectMapper objectMapper;
    private final HashingService hashing;

    public AuditService(AuditLogRepository repository, ObjectMapper objectMapper, HashingService hashing) {
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.hashing = hashing;
    }

    /** Audit an action by the current admin. */
    @Transactional(propagation = Propagation.MANDATORY)
    public AuditLog recordAdmin(String action, String entityType, Object entityId, String reason,
            Map<String, ?> before, Map<String, ?> after) {
        AdminPrincipal admin = CurrentAdmin.require();
        return save(AuditLog.ActorType.ADMIN, admin.id(), action, entityType, entityId, null, reason, before, after);
    }

    /** Audit an admin action on one booking; it appears in that booking's history. */
    @Transactional(propagation = Propagation.MANDATORY)
    public AuditLog recordAdminForBooking(Long bookingId, String action, String entityType, Object entityId, String reason,
            Map<String, ?> before, Map<String, ?> after) {
        AdminPrincipal admin = CurrentAdmin.require();
        return save(AuditLog.ActorType.ADMIN, admin.id(), action, entityType, entityId, bookingId, reason, before, after);
    }

    /** Audit an action performed by the system itself (e.g. bootstrap, scheduled jobs). */
    @Transactional(propagation = Propagation.MANDATORY)
    public AuditLog recordSystem(String action, String entityType, Object entityId, String reason,
            Map<String, ?> before, Map<String, ?> after) {
        return save(AuditLog.ActorType.SYSTEM, null, action, entityType, entityId, null, reason, before, after);
    }

    private AuditLog save(AuditLog.ActorType actor, Long adminId, String action, String entityType, Object entityId,
            Long bookingId, String reason, Map<String, ?> before, Map<String, ?> after) {
        AuditLog log = new AuditLog(actor, adminId, action, entityType, entityId == null ? null : entityId.toString(),
                bookingId, reason, toJson(before), toJson(after), RequestIdFilter.currentRequestId(),
                hashing.hash(ClientIp.current()));
        return repository.save(log);
    }

    private String toJson(Map<String, ?> data) {
        return data == null ? null : objectMapper.writeValueAsString(data);
    }
}
