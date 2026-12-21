package com.family.camp.audit;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Generated;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.generator.EventType;
import org.hibernate.type.SqlTypes;

/**
 * Append-only audit record (docs/17 §8.4). before/after hold safe JSON only, never secrets.
 * booking_id has no FK on purpose: audit rows outlive business rows.
 */
@Entity
@Immutable
@Table(name = "audit_log")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AuditLog {

	public enum ActorType { ADMIN, SYSTEM, PUBLIC }

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Generated(event = EventType.INSERT)
	@Column(name = "occurred_at", insertable = false, updatable = false)
	private Instant occurredAt;

	@Enumerated(EnumType.STRING)
	@Column(name = "actor_type", nullable = false)
	private ActorType actorType;

	@Column(name = "admin_user_id")
	private Long adminUserId;

	@Column(name = "action", nullable = false)
	private String action;

	@Column(name = "entity_type", nullable = false)
	private String entityType;

	@Column(name = "entity_id")
	private String entityId;

	@Column(name = "booking_id")
	private Long bookingId;

	@Column(name = "reason")
	private String reason;

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(name = "before_data")
	private String beforeData;

	@JdbcTypeCode(SqlTypes.JSON)
	@Column(name = "after_data")
	private String afterData;

	@Column(name = "request_id")
	private String requestId;

	@Column(name = "client_ip_hash", columnDefinition = "char(64)")
	private String clientIpHash;

	public AuditLog(ActorType actorType, Long adminUserId, String action, String entityType, String entityId,
			Long bookingId, String reason, String beforeData, String afterData, String requestId) {
		this(actorType, adminUserId, action, entityType, entityId, bookingId, reason, beforeData, afterData, requestId,
				null);
	}

	public AuditLog(ActorType actorType, Long adminUserId, String action, String entityType, String entityId,
			Long bookingId, String reason, String beforeData, String afterData, String requestId, String clientIpHash) {
		this.actorType = actorType;
		this.adminUserId = adminUserId;
		this.action = action;
		this.entityType = entityType;
		this.entityId = entityId;
		this.bookingId = bookingId;
		this.reason = reason;
		this.beforeData = beforeData;
		this.afterData = afterData;
		this.requestId = requestId;
		this.clientIpHash = clientIpHash;
	}

}
