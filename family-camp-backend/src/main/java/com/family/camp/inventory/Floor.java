package com.family.camp.inventory;

import java.time.Instant;

import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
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

/** Floor within a building. Never hard-deleted; deactivated only when all its rooms are inactive. */
@Entity
@Table(name = "floor")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Floor {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "building_id", nullable = false, updatable = false)
	private Building building;

	@Column(name = "name", nullable = false)
	private String name;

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

	public Floor(Building building, String name, int sortOrder) {
		this.building = building;
		this.name = name;
		this.sortOrder = sortOrder;
		this.active = true;
	}

	public void update(String name, int sortOrder, boolean active) {
		this.name = name;
		this.sortOrder = sortOrder;
		this.active = active;
	}

	public java.util.Map<String, Object> auditSnapshot() {
		java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
		m.put("name", name);
		m.put("sortOrder", sortOrder);
		m.put("active", active);
		return m;
	}

}
