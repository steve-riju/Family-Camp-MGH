package com.family.camp.booking;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

/** Idempotency-Key record; same (scope, key) with a different request hash is rejected. */
@Entity
@Table(name = "idempotency_record")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class IdempotencyRecord {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "scope", nullable = false, updatable = false)
	private String scope;

	@Column(name = "idempotency_key", nullable = false, updatable = false)
	private String idempotencyKey;

	@Column(name = "request_hash", nullable = false, updatable = false, columnDefinition = "char(64)")
	private String requestHash;

	@Column(name = "booking_id")
	private Long bookingId;

	@Generated(event = EventType.INSERT)
	@Column(name = "created_at", insertable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "expires_at", nullable = false)
	private Instant expiresAt;

	public IdempotencyRecord(String scope, String idempotencyKey, String requestHash, Instant expiresAt) {
		this.scope = scope;
		this.idempotencyKey = idempotencyKey;
		this.requestHash = requestHash;
		this.expiresAt = expiresAt;
	}

	public void attachBooking(Long bookingId) {
		this.bookingId = bookingId;
	}
}
