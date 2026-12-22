package com.family.camp.allocation;

import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Manual room allocation (docs/07 §7, docs/10 §4.5, docs/17 §7.8, D11, A5). */
public final class AllocationDtos {

    private AllocationDtos() {
    }

    /** One paid participant and their confirmed nights, each with its current room (if any). */
    public record QueueParticipant(
            long participantId,
            String fullName,
            int age,
            String ageCategory,
            String gender,
            String churchName,
            String place,
            String bookingReference,
            String accommodationType,
            String pool,
            String preference,
            List<QueueNight> nights) {
    }

    public record QueueNight(long accommodationNightId, LocalDate night, Long allocationId, Integer allocationVersion,
            Long roomId, String roomLabel) {
    }

    public record QueuePage(List<QueueParticipant> items, long total, int page, int size, Counts counts) {
    }

    /** Confirmed participant-nights awaiting a room / already in a room, over the whole camp. */
    public record Counts(long waiting, long allocated) {
    }

    /** A room that can take this pool, with per-night use. */
    public record RoomOption(
            long roomId,
            String building,
            String floor,
            String roomCode,
            String label,
            String genderPolicy,
            int physicalCapacity,
            int stock,
            String notes,
            List<RoomNight> nights) {
    }

    public record RoomNight(LocalDate night, int allocated, int remaining) {
    }

    public record Occupant(long allocationId, int version, long accommodationNightId, String fullName, int age,
            String gender, String ageCategory, String bookingReference, String accommodationType,
            OffsetDateTime assignedAt, String assignedBy, String note) {
    }

    public record RoomOccupancy(RoomOption room, List<NightOccupants> nights) {
    }

    public record NightOccupants(LocalDate night, List<Occupant> occupants) {
    }

    public record AllocationView(long allocationId, int version, long accommodationNightId, long participantId,
            LocalDate night, long roomId, String roomLabel) {
    }

    /** Several nights (e.g. "same room both nights") or several family members, all-or-nothing. */
    public record AllocateRequest(
            @NotEmpty @Size(max = 40) List<@NotNull Long> accommodationNightIds,
            @NotNull Long roomId,
            @Size(max = 500) String note) {
    }

    public record ReassignRequest(@NotNull Long roomId, @NotNull Integer version, @NotBlank @Size(max = 500) String reason) {
    }

    public record ReleaseRequest(@NotNull Integer version, @NotBlank @Size(max = 500) String reason) {
    }
}
