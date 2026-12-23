package com.family.camp.backup;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.support.TransactionTemplate;

import com.family.camp.audit.AuditService;
import com.family.camp.common.exception.BusinessException;
import com.family.camp.common.exception.ErrorCode;
import com.family.camp.config.AppProperties;
import com.family.camp.security.AdminPrincipal;

/** One backup at a time, failure handling, expiry and leftover cleanup (no database). */
class BackupServiceTest {

    @TempDir Path dir;

    private final DatabaseDumper dumper = mock(DatabaseDumper.class);
    private final TransactionTemplate tx = mock(TransactionTemplate.class);
    private final MutableClock clock = new MutableClock(Instant.parse("2027-01-10T04:30:00Z"));
    private BackupService service;

    @BeforeEach
    void setUp() throws Exception {
        signIn(1L);
        Files.writeString(dir.resolve("fc-backup-old.zip"), "stale");
        Files.writeString(dir.resolve("keep-me.txt"), "other");
        AppProperties props = new AppProperties(ZoneId.of("Asia/Kolkata"), null, null, null, null, null, null, null);
        service = new BackupService(dumper, mock(AuditService.class), tx, clock, props, dir.toString(), Duration.ofMinutes(30));
    }

    @AfterEach
    void tearDown() {
        service.shutdown();
        SecurityContextHolder.clearContext();
    }

    @Test
    void removesLeftoversAtStartupOnly() {
        assertThat(dir.resolve("fc-backup-old.zip")).doesNotExist();
        assertThat(dir.resolve("keep-me.txt")).exists();
    }

    @Test
    void secondBackupIsRefusedWhileOneRunsAndExpiresAfterRetention() throws Exception {
        CountDownLatch release = new CountDownLatch(1);
        when(dumper.dump(any(), anyString(), any(), any(), any())).thenAnswer(inv -> {
            ((IntConsumer) inv.getArgument(3)).accept(3);
            ((IntConsumer) inv.getArgument(4)).accept(1);
            release.await(5, TimeUnit.SECONDS);
            Files.writeString(inv.getArgument(0), "zip-bytes");
            return new DatabaseDumper.DumpSummary("family_camp_test", 3, 1, 42, Map.of());
        });

        var first = service.start();
        assertThat(first.state()).isEqualTo("RUNNING");
        assertThat(first.fileName()).isEqualTo("family-camp-backup-20270110-1000.zip"); // IST stamp

        signIn(2L);
        assertThatThrownBy(service::start).isInstanceOf(BusinessException.class)
            .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.BACKUP_IN_PROGRESS);
        assertThat(service.status().mine()).isFalse();

        release.countDown();
        awaitState("READY");
        signIn(1L);
        var ready = service.status();
        assertThat(ready.rows()).isEqualTo(42);
        assertThat(ready.sizeBytes()).isEqualTo(9);
        Path file = service.prepareDownload(first.id()).file();
        assertThat(file).exists();

        clock.advance(Duration.ofMinutes(31));
        assertThat(service.status().state()).isEqualTo("EXPIRED");
        assertThat(file).doesNotExist();
        assertThatThrownBy(() -> service.prepareDownload(first.id())).isInstanceOf(BusinessException.class)
            .extracting(e -> ((BusinessException) e).getErrorCode()).isEqualTo(ErrorCode.BACKUP_NOT_AVAILABLE);
    }

    @Test
    void failedBackupLeavesNoFileAndAllowsANewOne() throws Exception {
        when(dumper.dump(any(), anyString(), any(), any(), any())).thenAnswer(inv -> {
            Files.writeString(inv.getArgument(0), "partial");
            throw new java.sql.SQLException("boom");
        });
        service.start();
        awaitState("FAILED");
        try (var files = Files.list(dir)) {
            assertThat(files.map(p -> p.getFileName().toString()).filter(n -> n.startsWith("fc-backup-")).toList()).isEmpty();
        }
        assertThat(service.status().sizeBytes()).isNull();
        // a new attempt is accepted
        assertThat(service.start().state()).isIn("RUNNING", "FAILED");
    }

    private void awaitState(String state) throws InterruptedException {
        for (int i = 0; i < 100 && !state.equals(service.status().state()); i++) {
            Thread.sleep(20);
        }
        assertThat(service.status().state()).isEqualTo(state);
    }

    private static void signIn(long id) {
        AdminPrincipal p = new AdminPrincipal(id, "admin" + id, "Admin " + id, Instant.EPOCH, false);
        SecurityContextHolder.getContext().setAuthentication(UsernamePasswordAuthenticationToken.authenticated(p, null,
                List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
    }

    private static final class MutableClock extends Clock {
        private Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        void advance(Duration d) {
            now = now.plus(d);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
