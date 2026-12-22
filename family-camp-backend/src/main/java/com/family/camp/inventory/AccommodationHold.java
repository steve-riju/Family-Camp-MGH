package com.family.camp.inventory;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;

/**
 * Five-minute checkout hold (docs/17 §3.5, §7.2). At most one ACTIVE per booking
 * (uk on generated active_booking_id, not mapped). created_at/expires_at are set by the app.
 */
@Entity
@Table(name = "accommodation_hold")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AccommodationHold {

	public enum Status { ACTIVE, CONVERTED, EXPIRED, RELEASED }

	public enum CloseReason { PAID, TIMEOUT, ORDER_CREATION_FAILED, BOOKING_CANCELLED }

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "booking_id", nullable = false, updatable = false)
	private Long bookingId;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private Status status;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "expires_at", nullable = false)
	private Instant expiresAt;

	@Column(name = "closed_at")
	private Instant closedAt;

	@Enumerated(EnumType.STRING)
	@Column(name = "close_reason")
	private CloseReason closeReason;

	@Version
	@Column(name = "version", nullable = false)
	private int version;

	public AccommodationHold(Long bookingId, Instant createdAt, Instant expiresAt) {
		this.bookingId = bookingId;
		this.status = Status.ACTIVE;
		this.createdAt = createdAt;
		this.expiresAt = expiresAt;
	}

	public boolean isActive() {
		return status == Status.ACTIVE;
	}

	/** ACTIVE → closed exactly once (docs/17 L5); the caller holds the booking and hold locks. */
	public void close(Status next, CloseReason reason, Instant now) {
		if (status != Status.ACTIVE || next == Status.ACTIVE) {
			throw new IllegalStateException("hold " + id + " is " + status);
		}
		this.status = next;
		this.closeReason = reason;
		this.closedAt = now;
	}
}
