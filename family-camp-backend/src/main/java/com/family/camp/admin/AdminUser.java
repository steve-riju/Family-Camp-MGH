package com.family.camp.admin;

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
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

/** Admin portal account (table admin_user). One ADMIN role in V1 (D14). */
@Entity
@Table(name = "admin_user")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminUser {

	public enum Role { ADMIN }

	public enum Status { ACTIVE, DISABLED }

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "username", nullable = false)
	private String username;

	@Column(name = "display_name", nullable = false)
	private String displayName;

	@Column(name = "email")
	private String email;

	/** BCrypt hash; never plaintext. */
	@Column(name = "password_hash", nullable = false)
	private String passwordHash;

	@Enumerated(EnumType.STRING)
	@Column(name = "role", nullable = false)
	private Role role;

	@Enumerated(EnumType.STRING)
	@Column(name = "status", nullable = false)
	private Status status;

	@Column(name = "failed_login_count", nullable = false)
	private int failedLoginCount;

	@Column(name = "locked_until")
	private Instant lockedUntil;

	@Column(name = "password_changed_at", nullable = false)
	private Instant passwordChangedAt;

	@Column(name = "last_login_at")
	private Instant lastLoginAt;

	@Generated(event = EventType.INSERT)
	@Column(name = "created_at", insertable = false, updatable = false)
	private Instant createdAt;

	@Generated(event = { EventType.INSERT, EventType.UPDATE })
	@Column(name = "updated_at", insertable = false, updatable = false)
	private Instant updatedAt;

	@Version
	@Column(name = "version", nullable = false)
	private int version;

	public AdminUser(String username, String displayName, String passwordHash, Instant now) {
		this.username = username;
		this.displayName = displayName;
		this.passwordHash = passwordHash;
		this.role = Role.ADMIN;
		this.status = Status.ACTIVE;
		this.passwordChangedAt = now.truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
	}

	public void changePassword(String newHash, Instant now) {
		this.passwordHash = newHash;
		// DATETIME(3): keep millisecond precision so the session stamp matches what is stored
		this.passwordChangedAt = now.truncatedTo(java.time.temporal.ChronoUnit.MILLIS);
		this.failedLoginCount = 0;
		this.lockedUntil = null;
	}

	public void disable() {
		this.status = Status.DISABLED;
	}

	public void setEmail(String email) {
		this.email = email;
	}

	public boolean isLockedAt(Instant now) {
		return lockedUntil != null && lockedUntil.isAfter(now);
	}

	public boolean isActive() {
		return status == Status.ACTIVE;
	}

	public void recordSuccessfulLogin(Instant now) {
		this.failedLoginCount = 0;
		this.lockedUntil = null;
		this.lastLoginAt = now;
	}

	/** @return true if this failure locked the account */
	public boolean recordFailedLogin(Instant now, int maxFailedLogins, java.time.Duration lockoutDuration) {
		this.failedLoginCount++;
		if (this.failedLoginCount >= maxFailedLogins) {
			this.lockedUntil = now.plus(lockoutDuration);
			this.failedLoginCount = 0;
			return true;
		}
		return false;
	}

}
