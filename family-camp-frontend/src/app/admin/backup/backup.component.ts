import { Component, DestroyRef, OnInit, computed, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatDialog, MatDialogModule } from '@angular/material/dialog';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { Subscription, timer } from 'rxjs';

import { AdminApiService } from '../core/admin-api.service';
import { BackupStatus } from '../core/admin.models';
import { IstPipe, applyServerErrors } from '../core/format';
import { saveBlob } from '../core/labels';
import { BackupPasswordDialogComponent } from './backup-password-dialog.component';
import { BusyLabelComponent } from '../../core/ui/busy-label.component';
import { PulseLoaderComponent } from '../../core/ui/pulse-loader.component';

/** How often the page asks for progress while a backup is being built. */
export const BACKUP_POLL_MS = 1500;

/**
 * Database backup: the server builds a ZIP of SQL files from a consistent snapshot in the background (bookings
 * keep working), then the admin who started it downloads it once. Password re-entry, ownership, expiry and audit
 * are all enforced on the server; this page only shows the state.
 */
@Component({
  selector: 'app-backup',
  standalone: true,
  imports: [MatButtonModule, MatIconModule, MatDialogModule, MatProgressBarModule, IstPipe, BusyLabelComponent, PulseLoaderComponent],
  template: `
    <h1 class="page-title">Database backup</h1>
    <p class="muted dbk-lede">Download a copy of everything in the booking system as SQL files in one ZIP. Creating it does not pause registrations or payments.</p>

    @if (loading() && !job()) {
      <app-pulse-loader label="Checking for a recent backup…" />
    }
    @if (error()) {
      <p class="form-error" role="alert">{{ error() }} <button mat-button type="button" (click)="load()">Try again</button></p>
    }

    @if (!loading() || job()) {
      <section class="acc-card dbk-card" aria-live="polite">
        @switch (job()?.state) {
          @case ('RUNNING') {
            <div class="dbk-state">
              <mat-icon class="dbk-icon dbk-icon--busy" aria-hidden="true">cloud_sync</mat-icon>
              <div>
                <h2>Creating backup…</h2>
                <p class="muted">Started by {{ job()!.requestedBy }} at {{ job()!.startedAt | ist }}.
                  @if (job()!.tablesTotal) { Table {{ job()!.tablesDone }} of {{ job()!.tablesTotal }}. }</p>
              </div>
            </div>
            <mat-progress-bar [mode]="job()!.tablesTotal ? 'determinate' : 'indeterminate'" [value]="percent()"
              aria-label="Backup progress" />
            <p class="muted dbk-note">You can leave this page; the backup keeps going on the server.</p>
          }
          @case ('READY') {
            <div class="dbk-state">
              <mat-icon class="dbk-icon dbk-icon--ok" aria-hidden="true">inventory</mat-icon>
              <div>
                <h2>Backup ready</h2>
                @if (job()!.mine) {
                  <p class="dbk-file"><strong>{{ job()!.fileName }}</strong> <span class="muted">{{ size(job()!.sizeBytes) }} · {{ job()!.rows }} rows</span></p>
                  <p class="muted">Available until {{ job()!.expiresAt | ist }}. It is deleted from the server once you download it.</p>
                } @else {
                  <p class="muted">{{ job()!.requestedBy }} created a backup at {{ job()!.startedAt | ist }}. Only they can download it.</p>
                }
              </div>
            </div>
            <div class="dbk-actions">
              @if (job()!.mine) {
                <button mat-flat-button color="primary" type="button" (click)="download()" [disabled]="downloading()">
                  <app-busy [busy]="downloading()" busyText="Downloading…"><mat-icon>download</mat-icon> Download ZIP</app-busy>
                </button>
              }
              <button mat-stroked-button type="button" (click)="create()" [disabled]="downloading()">Create a new backup</button>
            </div>
            @if (downloading()) {
              <mat-progress-bar mode="indeterminate" aria-label="Downloading" />
            }
          }
          @default {
            <div class="dbk-state">
              <mat-icon class="dbk-icon" [class.dbk-icon--bad]="job()?.state === 'FAILED'" aria-hidden="true">{{ idleIcon() }}</mat-icon>
              <div>
                <h2>{{ idleTitle() }}</h2>
                <p class="muted">{{ idleText() }}</p>
              </div>
            </div>
            <div class="dbk-actions">
              <button mat-flat-button color="primary" type="button" (click)="create()">
                <mat-icon>backup</mat-icon> {{ job()?.state === 'FAILED' ? 'Try again' : 'Create backup' }}
              </button>
            </div>
          }
        }
      </section>
    }

    <div class="dbk-grid">
      <section class="dbk-info">
        <h2>What's in the ZIP</h2>
        <ul>
          <li>One complete SQL file with every table, row and report view, ready to restore with a single <code>mysql</code> command.</li>
          <li>Each table again as its own SQL file, for checking or restoring one table.</li>
          <li>A README with restore steps, and a manifest with row counts and checksums.</li>
        </ul>
      </section>
      <section class="dbk-info dbk-info--warn">
        <h2><mat-icon aria-hidden="true">shield</mat-icon> Keep it private</h2>
        <p>It holds names, ages, mobile numbers, payments and administrator sign-in details. Save it only to a private
          place, never share it in chats or email, and delete old copies. Every backup is recorded in the audit log.</p>
      </section>
    </div>
  `,
})
export class BackupComponent implements OnInit {
  private readonly api = inject(AdminApiService);
  private readonly dialog = inject(MatDialog);
  private poll?: Subscription;
  private inflight?: Subscription;

  readonly job = signal<BackupStatus | null>(null);
  readonly loading = signal(false);
  readonly downloading = signal(false);
  readonly error = signal<string | null>(null);

  readonly percent = computed(() => {
    const j = this.job();
    return j && j.tablesTotal ? Math.round((100 * j.tablesDone) / j.tablesTotal) : 0;
  });
  readonly idleIcon = computed(() => {
    switch (this.job()?.state) {
      case 'FAILED':
        return 'error';
      case 'DOWNLOADED':
        return 'task_alt';
      default:
        return 'backup';
    }
  });
  readonly idleTitle = computed(() => {
    switch (this.job()?.state) {
      case 'FAILED':
        return 'The backup could not be created';
      case 'DOWNLOADED':
        return 'Backup downloaded';
      case 'EXPIRED':
        return 'The last backup expired';
      default:
        return 'No backup waiting';
    }
  });
  readonly idleText = computed(() => {
    const j = this.job();
    switch (j?.state) {
      case 'FAILED':
        return 'Nothing was saved. Try again in a moment; if it keeps failing, the server log has the details.';
      case 'DOWNLOADED':
        return `${j.fileName} was downloaded and the server copy deleted. Keep the file somewhere private.`;
      case 'EXPIRED':
        return 'It was not downloaded in time and has been deleted from the server. Create a new one.';
      default:
        return 'Create a backup, then download it to this device as a ZIP file.';
    }
  });

  constructor() {
    inject(DestroyRef).onDestroy(() => {
      this.poll?.unsubscribe();
      this.inflight?.unsubscribe();
    });
  }

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    this.inflight?.unsubscribe();
    this.loading.set(!this.job());
    this.error.set(null);
    this.inflight = this.api.getBackup().subscribe({
      next: (status) => {
        this.loading.set(false);
        this.apply(status);
      },
      error: (err: unknown) => {
        this.loading.set(false);
        this.error.set(applyServerErrors(null, err));
      },
    });
  }

  create(): void {
    this.dialog
      .open(BackupPasswordDialogComponent, { width: '460px', maxWidth: '94vw' })
      .afterClosed()
      .subscribe((status?: BackupStatus) => {
        if (status) {
          this.error.set(null);
          this.apply(status);
        }
      });
  }

  download(): void {
    const j = this.job();
    if (!j) {
      return;
    }
    this.downloading.set(true);
    this.error.set(null);
    this.api.downloadBackup(j.id).subscribe({
      next: (res) => {
        this.downloading.set(false);
        saveBlob(res.body as Blob, res.headers.get('Content-Disposition'), j.fileName);
        this.load();
      },
      error: () => {
        this.downloading.set(false);
        this.error.set('The download did not finish. If the backup is still listed as ready, try again.');
        this.load();
      },
    });
  }

  size(bytes: number | null): string {
    if (bytes == null) {
      return '';
    }
    if (bytes < 1024) {
      return `${bytes} B`;
    }
    if (bytes < 1024 * 1024) {
      return `${(bytes / 1024).toFixed(0)} KB`;
    }
    return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
  }

  private apply(status: BackupStatus | null): void {
    this.job.set(status);
    this.poll?.unsubscribe();
    if (status?.state === 'RUNNING') {
      this.poll = timer(BACKUP_POLL_MS).subscribe(() => this.load());
    }
  }
}
