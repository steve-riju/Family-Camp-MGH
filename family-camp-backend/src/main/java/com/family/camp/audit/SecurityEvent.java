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
import org.hibernate.generator.EventType;

/** Abuse-monitoring event; subjects are HMAC hashes, never raw mobile numbers or usernames. */
@Entity
@Immutable
@Table(name = "security_event")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class SecurityEvent {

	public enum Type {
		ADMIN_LOGIN_SUCCEEDED, ADMIN_LOGIN_FAILED, ADMIN_ACCOUNT_LOCKED,
		LOOKUP_MATCH, LOOKUP_NO_MATCH, LOOKUP_RATE_LIMITED,
		BOOKING_RATE_LIMITED, WEBHOOK_SIGNATURE_INVALID
	}

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Generated(event = EventType.INSERT)
	@Column(name = "occurred_at", insertable = false, updatable = false)
	private Instant occurredAt;

	@Enumerated(EnumType.STRING)
	@Column(name = "event_type", nullable = false)
	private Type eventType;

	@Column(name = "client_ip_hash", columnDefinition = "char(64)")
	private String clientIpHash;

	@Column(name = "subject_hash", columnDefinition = "char(64)")
	private String subjectHash;

	@Column(name = "detail")
	private String detail;

	public SecurityEvent(Type eventType, String clientIpHash, String subjectHash, String detail) {
		this.eventType = eventType;
		this.clientIpHash = clientIpHash;
		this.subjectHash = subjectHash;
		this.detail = detail;
	}

}
