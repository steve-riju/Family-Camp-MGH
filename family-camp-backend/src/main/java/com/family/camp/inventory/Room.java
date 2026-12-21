package com.family.camp.inventory;

import java.time.Instant;

import jakarta.persistence.FetchType;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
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

/**
 * Room with stock configured once and applied to each night independently (D4).
 * DB checks: bed_stock + mat_stock <= physical_capacity; beds only in FAMILY rooms; mats only in
 * MALE/FEMALE rooms (A4). Pool totals are recomputed by the inventory service on every change.
 */
@Entity
@Table(name = "room")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Room {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "floor_id", nullable = false, updatable = false)
	private Floor floor;

	@Column(name = "room_code", nullable = false)
	private String roomCode;

	@Enumerated(EnumType.STRING)
	@Column(name = "gender_policy", nullable = false)
	private AccommodationPool genderPolicy;

	@Column(name = "physical_capacity", nullable = false)
	private int physicalCapacity;

	@Column(name = "bed_stock", nullable = false)
	private int bedStock;

	@Column(name = "mat_stock", nullable = false)
	private int matStock;

	@Column(name = "active", nullable = false)
	private boolean active;

	@Column(name = "notes")
	private String notes;

	@Generated(event = EventType.INSERT)
	@Column(name = "created_at", insertable = false, updatable = false)
	private Instant createdAt;

	@Generated(event = { EventType.INSERT, EventType.UPDATE })
	@Column(name = "updated_at", insertable = false, updatable = false)
	private Instant updatedAt;

	@Version
	@Column(name = "version", nullable = false)
	private int version;

	public Room(Floor floor, String roomCode, AccommodationPool genderPolicy, int physicalCapacity, int bedStock,
			int matStock, String notes) {
		this.floor = floor;
		this.roomCode = roomCode;
		this.genderPolicy = genderPolicy;
		this.physicalCapacity = physicalCapacity;
		this.bedStock = bedStock;
		this.matStock = matStock;
		this.notes = notes;
		this.active = true;
	}

	public void update(String roomCode, AccommodationPool genderPolicy, int physicalCapacity, int bedStock, int matStock,
			boolean active, String notes) {
		this.roomCode = roomCode;
		this.genderPolicy = genderPolicy;
		this.physicalCapacity = physicalCapacity;
		this.bedStock = bedStock;
		this.matStock = matStock;
		this.active = active;
		this.notes = notes;
	}

	public java.util.Map<String, Object> auditSnapshot() {
		java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
		m.put("roomCode", roomCode);
		m.put("genderPolicy", genderPolicy);
		m.put("physicalCapacity", physicalCapacity);
		m.put("bedStock", bedStock);
		m.put("matStock", matStock);
		m.put("active", active);
		m.put("notes", notes);
		return m;
	}

}
