package com.family.camp.admin;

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

/** Single-use password reset token; only the SHA-256 hash is stored (A10). */
@Entity
@Table(name = "admin_password_reset_token")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class AdminPasswordResetToken {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "admin_user_id", nullable = false)
	private Long adminUserId;

	@Column(name = "token_hash", nullable = false, columnDefinition = "char(64)")
	private String tokenHash;

	@Generated(event = EventType.INSERT)
	@Column(name = "created_at", insertable = false, updatable = false)
	private Instant createdAt;

	@Column(name = "expires_at", nullable = false)
	private Instant expiresAt;

	@Column(name = "used_at")
	private Instant usedAt;

}
