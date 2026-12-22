package com.family.camp.inventory;

import java.time.Instant;
import java.time.LocalDate;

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
import org.hibernate.annotations.DynamicUpdate;
import org.hibernate.annotations.Generated;
import org.hibernate.generator.EventType;

/**
 * Per night x type x pool counters (six seeded rows). The database guarantees
 * held + paid_unallocated + allocated <= total and no negative counter.
 * available_quantity is a MySQL generated column (read-only).
 */
@Entity
@DynamicUpdate
@Table(name = "inventory_pool")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class InventoryPool {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "night_date", nullable = false, updatable = false)
	private LocalDate nightDate;

	@Enumerated(EnumType.STRING)
	@Column(name = "accommodation_type", nullable = false, updatable = false)
	private AccommodationType accommodationType;

	@Enumerated(EnumType.STRING)
	@Column(name = "pool_code", nullable = false, updatable = false)
	private AccommodationPool poolCode;

	@Column(name = "total_quantity", nullable = false)
	private int totalQuantity;

	@Column(name = "held_quantity", nullable = false)
	private int heldQuantity;

	@Column(name = "paid_unallocated_quantity", nullable = false)
	private int paidUnallocatedQuantity;

	@Column(name = "allocated_quantity", nullable = false)
	private int allocatedQuantity;

	@Generated(event = { EventType.INSERT, EventType.UPDATE })
	@Column(name = "available_quantity", insertable = false, updatable = false)
	private int availableQuantity;

	@Generated(event = { EventType.INSERT, EventType.UPDATE })
	@Column(name = "updated_at", insertable = false, updatable = false)
	private Instant updatedAt;

	@Version
	@Column(name = "version", nullable = false)
	private int version;

	/** Places committed to bookings: held + paid-unallocated + allocated. */
	public int committedQuantity() {
		return heldQuantity + paidUnallocatedQuantity + allocatedQuantity;
	}

	/** Same formula as the generated column, valid before a refresh. */
	public int computedAvailable() {
		return totalQuantity - committedQuantity();
	}

	/** Caller holds the row lock and has checked the result against committedQuantity(). */
	public void adjustTotal(int delta) {
		int next = totalQuantity + delta;
		if (next < committedQuantity()) {
			throw new IllegalStateException("total below commitments");
		}
		this.totalQuantity = next;
	}

	/** Checkout: take n places into held (caller checked availability under the pool lock). */
	public void hold(int n) {
		if (computedAvailable() < n) {
			throw new IllegalStateException("pool " + id + " has fewer than " + n + " places");
		}
		this.heldQuantity += n;
	}

	/** Hold expired or released. */
	public void releaseHold(int n) {
		this.heldQuantity -= n;
	}

	/** Paid hold: held → paid-unallocated. */
	public void convertHeld(int n) {
		this.heldQuantity -= n;
		this.paidUnallocatedQuantity += n;
	}

	/** Late payment re-reservation straight from available (A9b; caller checked availability). */
	public void reservePaid(int n) {
		if (computedAvailable() < n) {
			throw new IllegalStateException("pool " + id + " has fewer than " + n + " places");
		}
		this.paidUnallocatedQuantity += n;
	}

	/** Room assigned: paid-unallocated → allocated (caller holds the pool lock). */
	public void allocate(int n) {
		if (paidUnallocatedQuantity < n) {
			throw new IllegalStateException("pool " + id + " has fewer than " + n + " paid-unallocated places");
		}
		this.paidUnallocatedQuantity -= n;
		this.allocatedQuantity += n;
	}

	/** Room allocation released without replacement: allocated → paid-unallocated. */
	public void unallocate(int n) {
		if (allocatedQuantity < n) {
			throw new IllegalStateException("pool " + id + " has fewer than " + n + " allocated places");
		}
		this.allocatedQuantity -= n;
		this.paidUnallocatedQuantity += n;
	}

	/** Paid place without a room given up (admin edit or cancellation): paid-unallocated −n. */
	public void releasePaid(int n) {
		if (paidUnallocatedQuantity < n) {
			throw new IllegalStateException("pool " + id + " has fewer than " + n + " paid-unallocated places");
		}
		this.paidUnallocatedQuantity -= n;
	}

	/** Allocated place given up together with its room (admin edit or cancellation): allocated −n. */
	public void releaseAllocated(int n) {
		if (allocatedQuantity < n) {
			throw new IllegalStateException("pool " + id + " has fewer than " + n + " allocated places");
		}
		this.allocatedQuantity -= n;
	}
}
