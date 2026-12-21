package com.family.camp.inventory;

import java.time.LocalDate;
import java.util.List;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Admin building/floor/room and inventory DTOs. Updates are full replacements of the editable
 * fields and carry the version the client last read.
 */
public final class AdminAccommodationDtos {

    /** Input sanity bound per room; not a business rule. */
    static final int MAX_ROOM_PLACES = 1000;

    private AdminAccommodationDtos() {
    }

    // ------------------------------------------------------------------ views

    public record BuildingView(Long id, String name, String notes, int sortOrder, boolean active, int version,
            List<FloorView> floors) {
    }

    public record FloorView(Long id, Long buildingId, String name, int sortOrder, boolean active, int version,
            List<RoomView> rooms) {
    }

    public record RoomView(Long id, Long floorId, String roomCode, AccommodationPool genderPolicy,
            AccommodationType accommodationType, int physicalCapacity, int bedStock, int matStock, boolean active,
            String notes, int version) {
    }

    public record PoolChange(LocalDate nightDate, AccommodationType type, AccommodationPool pool, int totalBefore,
            int totalAfter) {
    }

    public record PoolSummary(AccommodationType type, AccommodationPool pool, int total, int held,
            int paidUnallocated, int allocated, int available, int configuredRoomStock, boolean consistent) {
    }

    public record NightSummary(LocalDate nightDate, List<PoolSummary> pools) {
    }

    public record InventorySummary(List<NightSummary> nights, boolean consistent) {
    }

    // ------------------------------------------------------------------ requests

    public record CreateBuildingRequest(
            @NotBlank @Size(max = 100) String name,
            @Size(max = 500) String notes,
            @Min(0) @Max(100000) Integer sortOrder) {
    }

    public record UpdateBuildingRequest(
            @NotBlank @Size(max = 100) String name,
            @Size(max = 500) String notes,
            @NotNull @Min(0) @Max(100000) Integer sortOrder,
            @NotNull Boolean active,
            @NotNull Integer version) {
    }

    public record CreateFloorRequest(
            @NotBlank @Size(max = 50) String name,
            @Min(0) @Max(100000) Integer sortOrder) {
    }

    public record UpdateFloorRequest(
            @NotBlank @Size(max = 50) String name,
            @NotNull @Min(0) @Max(100000) Integer sortOrder,
            @NotNull Boolean active,
            @NotNull Integer version) {
    }

    public record CreateRoomRequest(
            @NotBlank @Size(max = 30) String roomCode,
            @NotNull AccommodationPool genderPolicy,
            @NotNull @Min(0) @Max(MAX_ROOM_PLACES) Integer physicalCapacity,
            @NotNull @Min(0) @Max(MAX_ROOM_PLACES) Integer bedStock,
            @NotNull @Min(0) @Max(MAX_ROOM_PLACES) Integer matStock,
            @Size(max = 500) String notes) {
    }

    /** reason is required when policy, capacity, stock or active status changes (audited, D12). */
    public record UpdateRoomRequest(
            @NotBlank @Size(max = 30) String roomCode,
            @NotNull AccommodationPool genderPolicy,
            @NotNull @Min(0) @Max(MAX_ROOM_PLACES) Integer physicalCapacity,
            @NotNull @Min(0) @Max(MAX_ROOM_PLACES) Integer bedStock,
            @NotNull @Min(0) @Max(MAX_ROOM_PLACES) Integer matStock,
            @NotNull Boolean active,
            @Size(max = 500) String notes,
            @Size(max = 500) String reason,
            @NotNull Integer version) {
    }
}
