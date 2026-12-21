package com.family.camp.inventory;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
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

/** Accommodation building/area. Never hard-deleted; deactivated only when all its rooms are inactive. */
@Entity
@Table(name = "building")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Building {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "name", nullable = false)
	private String name;

	@Column(name = "notes")
	private String notes;

	@Column(name = "active", nullable = false)
	private boolean active;

	@Column(name = "sort_order", nullable = false)
	private int sortOrder;

	@Generated(event = EventType.INSERT)
	@Column(name = "created_at", insertable = false, updatable = false)
	private Instant createdAt;

	@Generated(event = { EventType.INSERT, EventType.UPDATE })
	@Column(name = "updated_at", insertable = false, updatable = false)
	private Instant updatedAt;

	@Version
	@Column(name = "version", nullable = false)
	private int version;

	public Building(String name, String notes, int sortOrder) {
		this.name = name;
		this.notes = notes;
		this.sortOrder = sortOrder;
		this.active = true;
	}

	public void update(String name, String notes, int sortOrder, boolean active) {
		this.name = name;
		this.notes = notes;
		this.sortOrder = sortOrder;
		this.active = active;
	}

	public java.util.Map<String, Object> auditSnapshot() {
		java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
		m.put("name", name);
		m.put("notes", notes);
		m.put("sortOrder", sortOrder);
		m.put("active", active);
		return m;
	}

}
