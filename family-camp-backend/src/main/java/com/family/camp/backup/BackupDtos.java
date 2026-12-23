package com.family.camp.backup;

import java.time.OffsetDateTime;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** API shapes for admin database backups (never contain data, paths or secrets). */
public final class BackupDtos {

    private BackupDtos() {
    }

    /** Step-up: the admin re-enters their own password before every backup. */
    public record StartBackupRequest(@NotBlank @Size(max = 128) String password) {
        @Override
        public String toString() {
            return "StartBackupRequest[password=****]";
        }
    }

    /**
     * @param state         RUNNING, READY, FAILED, DOWNLOADED or EXPIRED
     * @param startedAt     times are IST offset date-times, like every admin API
     * @param mine          whether the viewing admin started it (only they may download it)
     * @param sizeBytes     ZIP size while READY
     * @param rows          rows written (READY/DOWNLOADED)
     */
    public record BackupStatus(String id, String state, String requestedBy, boolean mine, OffsetDateTime startedAt,
            OffsetDateTime finishedAt, OffsetDateTime expiresAt, int tablesDone, int tablesTotal, Long sizeBytes, Long rows,
            String fileName) {
    }
}
