package com.family.camp.settings;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Version;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

/**
 * Singleton event/registration settings (id = 1, seeded by V11). Window instants are UTC;
 * closes_at is exclusive. Registration is open only in SCHEDULED mode inside the window and
 * with a LOCKED pricing version (docs/17 §8.1).
 */
@Entity
@Table(name = "camp_settings")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class CampSettings {

	public static final byte SINGLETON_ID = 1;

	public enum RegistrationMode { SCHEDULED, PAUSED, CLOSED_PERMANENTLY }

	@Id
	@Column(name = "id")
	private Byte id;

	@Column(name = "event_name", nullable = false)
	private String eventName;

	@Column(name = "registration_opens_at", nullable = false)
	private Instant registrationOpensAt;

	@Column(name = "registration_closes_at", nullable = false)
	private Instant registrationClosesAt;

	@Enumerated(EnumType.STRING)
	@Column(name = "registration_mode", nullable = false)
	private RegistrationMode registrationMode;

	@Column(name = "mode_reason")
	private String modeReason;

	@Column(name = "public_help_phone")
	private String publicHelpPhone;

	@Column(name = "public_help_email")
	private String publicHelpEmail;

	@Column(name = "terms_version")
	private String termsVersion;

	@Generated(event = { EventType.INSERT, EventType.UPDATE })
	@Column(name = "updated_at", insertable = false, updatable = false)
	private Instant updatedAt;

	@Column(name = "updated_by")
	private Long updatedBy;

	@Version
	@Column(name = "version", nullable = false)
	private int version;

	public boolean isPermanentlyClosed() {
		return registrationMode == RegistrationMode.CLOSED_PERMANENTLY;
	}

	public void updateEventDetails(String eventName, String publicHelpPhone, String publicHelpEmail, String termsVersion,
			Long adminId) {
		this.eventName = eventName;
		this.publicHelpPhone = publicHelpPhone;
		this.publicHelpEmail = publicHelpEmail;
		this.termsVersion = termsVersion;
		this.updatedBy = adminId;
	}

	/** Caller validates closesAt &gt; opensAt and that registration is not permanently closed. */
	public void changeWindow(Instant opensAt, Instant closesAt, Long adminId) {
		this.registrationOpensAt = opensAt;
		this.registrationClosesAt = closesAt;
		this.updatedBy = adminId;
	}

	/** Caller validates the transition. */
	public void changeMode(RegistrationMode mode, String reason, Long adminId) {
		this.registrationMode = mode;
		this.modeReason = reason;
		this.updatedBy = adminId;
	}

	/** Safe before/after values for the audit log. */
	public Map<String, Object> auditSnapshot() {
		Map<String, Object> m = new LinkedHashMap<>();
		m.put("eventName", eventName);
		m.put("registrationOpensAt", registrationOpensAt);
		m.put("registrationClosesAtExclusive", registrationClosesAt);
		m.put("registrationMode", registrationMode);
		m.put("modeReason", modeReason);
		m.put("publicHelpPhone", publicHelpPhone);
		m.put("publicHelpEmail", publicHelpEmail);
		m.put("termsVersion", termsVersion);
		return m;
	}

}
