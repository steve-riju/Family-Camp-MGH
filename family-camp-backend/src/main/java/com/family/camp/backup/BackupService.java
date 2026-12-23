package com.family.camp.backup;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.family.camp.audit.AuditAction;
import com.family.camp.audit.AuditService;
import com.family.camp.backup.BackupDtos.BackupStatus;
import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;
import com.family.camp.config.AppProperties;
import com.family.camp.security.AdminPrincipal;
import com.family.camp.security.CurrentAdmin;

import jakarta.annotation.PreDestroy;

/**
 * Admin database backups. One backup at a time is built by a single dedicated background thread into a private
 * temporary ZIP, so the admin's request returns at once and no web request thread or extra pool connection is
 * held while it runs (the dump itself uses one pooled connection and a non-locking InnoDB snapshot).
 *
 * <p>The ZIP holds every participant's personal data, so: only the admin who started it may download it; it is
 * deleted after a completed download, after {@code app.backup.retention} (default 30 minutes), on the next backup
 * and on shutdown; files left over from a crash are removed at start-up. Creating and downloading are audited.
 * Only the latest job is kept, in memory (a restart forgets it, which is fine for a download-now feature).
 */
@Service
public class BackupService {

    private static final Logger log = LoggerFactory.getLogger(BackupService.class);
    private static final String FILE_PREFIX = "fc-backup-";
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm");

    private final DatabaseDumper dumper;
    private final AuditService audit;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final ZoneId zone;
    private final Path dir;
    private final Duration retention;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "db-backup");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });
    private final AtomicReference<BackupJob> current = new AtomicReference<>();

    public BackupService(DatabaseDumper dumper, AuditService audit, TransactionTemplate tx, Clock clock,
            AppProperties props, @Value("${app.backup.dir:}") String dir,
            @Value("${app.backup.retention:30m}") Duration retention) throws IOException {
        this.dumper = dumper;
        this.audit = audit;
        this.tx = tx;
        this.clock = clock;
        this.zone = props.businessZone();
        this.dir = (dir == null || dir.isBlank() ? Path.of(System.getProperty("java.io.tmpdir"), "family-camp-backups")
                : Path.of(dir)).toAbsolutePath();
        this.retention = retention;
        Files.createDirectories(this.dir);
        removeLeftovers();
    }

    /** Latest job (or null), expiring it first if its download window has passed. */
    public BackupStatus status() {
        expireIfDue();
        BackupJob job = current.get();
        return job == null ? null : job.toStatus(CurrentAdmin.require().id(), zone);
    }

    /**
     * Starts a backup for the signed-in admin (password already re-checked by the caller). Refused with
     * BACKUP_IN_PROGRESS while another one is still running.
     */
    public BackupStatus start() {
        AdminPrincipal me = CurrentAdmin.require();
        expireIfDue();
        Instant now = clock.instant();
        String stamp = STAMP.format(now.atZone(zone));
        String id = UUID.randomUUID().toString();
        BackupJob job = new BackupJob(id, me.id(), me.displayName(), now, "family-camp-backup-" + stamp + ".zip",
                dir.resolve(FILE_PREFIX + id + ".zip"));
        BackupJob previous = current.get();
        if (previous != null && previous.isRunning()) {
            throw new BusinessException(ErrorCode.BACKUP_IN_PROGRESS);
        }
        if (!current.compareAndSet(previous, job)) { // another admin started one at the same moment
            throw new BusinessException(ErrorCode.BACKUP_IN_PROGRESS);
        }
        if (previous != null) {
            previous.discardFile();
        }
        tx.executeWithoutResult(s -> audit.recordAdmin(AuditAction.DATABASE_BACKUP_CREATED, "database_backup", id, null,
                null, Map.of("fileName", job.fileName)));
        worker.execute(() -> run(job, stamp));
        return job.toStatus(me.id(), zone);
    }

    private void run(BackupJob job, String stamp) {
        long t0 = System.nanoTime();
        try {
            createPrivateFile(job.file);
            DatabaseDumper.DumpSummary summary = dumper.dump(job.file, stamp, job.startedAt,
                    total -> job.tablesTotal = total, done -> job.tablesDone = done);
            job.ready(Files.size(job.file), summary.tables(), summary.rows(), clock.instant(),
                    clock.instant().plus(retention));
            log.info("Database backup {} ready: {} tables, {} views, {} rows, {} bytes in {} ms", job.id,
                    summary.tables(), summary.views(), summary.rows(), job.sizeBytes,
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0));
        } catch (Exception | Error e) {
            log.error("Database backup {} failed", job.id, e);
            job.failed(clock.instant());
            job.discardFile();
        }
    }

    /**
     * Checks that the signed-in admin may download {@code id} now, audits the download and returns the file.
     * The caller streams it and then calls {@link #downloaded}.
     */
    public Download prepareDownload(String id) {
        AdminPrincipal me = CurrentAdmin.require();
        expireIfDue();
        BackupJob job = current.get();
        if (job == null || !job.id.equals(id)) {
            throw new BusinessException(ErrorCode.BACKUP_NOT_AVAILABLE);
        }
        if (!job.requestedBy.equals(me.id())) {
            throw new BusinessException(ErrorCode.FORBIDDEN, "Only the administrator who created this backup can download it.");
        }
        if (job.state != BackupJob.State.READY || !Files.isRegularFile(job.file)) {
            throw new BusinessException(job.isRunning() ? ErrorCode.BACKUP_IN_PROGRESS : ErrorCode.BACKUP_NOT_AVAILABLE);
        }
        tx.executeWithoutResult(s -> audit.recordAdmin(AuditAction.DATABASE_BACKUP_DOWNLOADED, "database_backup", id,
                null, null, Map.of("fileName", job.fileName, "sizeBytes", job.sizeBytes)));
        return new Download(job.id, job.file, job.fileName, job.sizeBytes);
    }

    /** Called after the whole file was sent: the server copy is deleted (the admin now holds the only copy). */
    public void downloaded(String id) {
        BackupJob job = current.get();
        if (job != null && job.id.equals(id)) {
            job.downloaded(clock.instant());
            job.discardFile();
        }
    }

    public record Download(String id, Path file, String fileName, long sizeBytes) {
    }

    /** Deletes a finished backup once its download window has passed (also checked on every status call). */
    @Scheduled(fixedDelayString = "PT5M", initialDelayString = "PT5M")
    public void expireIfDue() {
        BackupJob job = current.get();
        if (job != null && job.state == BackupJob.State.READY && job.expiresAt != null
                && !clock.instant().isBefore(job.expiresAt)) {
            job.expired();
            job.discardFile();
        }
    }

    @PreDestroy
    void shutdown() {
        worker.shutdownNow();
        BackupJob job = current.get();
        if (job != null) {
            job.discardFile();
        }
    }

    Path directory() {
        return dir;
    }

    private void removeLeftovers() {
        try (Stream<Path> files = Files.list(dir)) {
            files.filter(p -> {
                String n = p.getFileName().toString();
                return n.startsWith(FILE_PREFIX) || n.startsWith("fc-dump-");
            }).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException e) {
                    log.warn("Could not delete old backup file {}", p.getFileName());
                }
            });
        } catch (IOException e) {
            log.warn("Could not clean the backup directory", e);
        }
    }

    /** Owner-only permissions where the file system supports them (Linux servers). */
    private static void createPrivateFile(Path file) throws IOException {
        if (FileSystems.getDefault().supportedFileAttributeViews().contains("posix")) {
            Files.createFile(file, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));
        } else {
            Files.createFile(file);
        }
    }

    /** In-memory state of one backup; fields written by the worker thread are volatile. */
    static final class BackupJob {
        enum State { RUNNING, READY, FAILED, DOWNLOADED, EXPIRED }

        final String id;
        final Long requestedBy;
        final String requestedByName;
        final Instant startedAt;
        final String fileName;
        final Path file;
        volatile State state = State.RUNNING;
        volatile int tablesTotal;
        volatile int tablesDone;
        volatile long sizeBytes;
        volatile long rows;
        volatile Instant finishedAt;
        volatile Instant expiresAt;

        BackupJob(String id, Long requestedBy, String requestedByName, Instant startedAt, String fileName, Path file) {
            this.id = id;
            this.requestedBy = requestedBy;
            this.requestedByName = requestedByName;
            this.startedAt = startedAt;
            this.fileName = fileName;
            this.file = file;
        }

        boolean isRunning() {
            return state == State.RUNNING;
        }

        void ready(long size, int tables, long rowCount, Instant at, Instant expires) {
            sizeBytes = size;
            tablesDone = tables;
            rows = rowCount;
            finishedAt = at;
            expiresAt = expires;
            state = State.READY;
        }

        void failed(Instant at) {
            finishedAt = at;
            state = State.FAILED;
        }

        void downloaded(Instant at) {
            state = State.DOWNLOADED;
        }

        void expired() {
            state = State.EXPIRED;
        }

        private static java.time.OffsetDateTime ist(Instant t, ZoneId zone) {
            return t == null ? null : t.atZone(zone).toOffsetDateTime();
        }

        void discardFile() {
            try {
                Files.deleteIfExists(file);
            } catch (IOException e) {
                LoggerFactory.getLogger(BackupService.class).warn("Could not delete backup file {}", file.getFileName());
            }
        }

        BackupStatus toStatus(Long viewer, ZoneId zone) {
            return new BackupStatus(id, state.name(), requestedByName, requestedBy.equals(viewer), ist(startedAt, zone),
                    ist(finishedAt, zone), ist(expiresAt, zone), tablesDone, tablesTotal, state == State.READY ? sizeBytes : null,
                    state == State.READY || state == State.DOWNLOADED ? rows : null, fileName);
        }
    }
}
