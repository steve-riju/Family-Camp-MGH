import { Component, OnInit, computed, inject, signal } from '@angular/core';
import { FormBuilder, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatChipsModule } from '@angular/material/chips';
import { MatDialog, MatDialogModule } from '@angular/material/dialog';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { MatSnackBar, MatSnackBarModule } from '@angular/material/snack-bar';
import { Observable } from 'rxjs';

import { AdminApiService } from '../core/admin-api.service';
import { CampSettings, RegistrationState } from '../core/admin.models';
import { IstPipe, applyServerErrors, inputToIstLocal, istIsoToInput, serverError } from '../core/format';
import { ReasonDialogComponent, ReasonDialogData } from '../core/reason-dialog.component';
import { SkeletonComponent } from '../../core/ui/skeleton.component';
import { StatePanelComponent } from '../../core/ui/state-panel.component';
import { ErrorView, errorView } from '../core/error-view';
import { BusyLabelComponent } from '../../core/ui/busy-label.component';
import { WorkStatusComponent } from '../../core/ui/work-status.component';
import { actionError } from '../core/error-view';
import { ApiError } from '../../core/api/api-response';

const STATE_LABELS: Record<RegistrationState, string> = {
  OPEN: 'Open',
  NOT_YET_OPEN: 'Not yet open',
  CLOSED: 'Closed (window ended)',
  PAUSED: 'Paused',
  CLOSED_PERMANENTLY: 'Closed permanently',
  PRICING_NOT_LOCKED: 'Cannot open: pricing not locked',
};

/** D1 registration window and controls. All times are IST; the closing minute is included (A7). */
@Component({
  selector: 'app-registration-settings',
  standalone: true,
  imports: [
    ReactiveFormsModule,
    MatCardModule,
    MatChipsModule,
    MatFormFieldModule,
    MatInputModule,
    MatButtonModule,
    MatDialogModule,
    MatProgressBarModule,
    MatSnackBarModule,
    IstPipe,
    SkeletonComponent,
    StatePanelComponent,
    BusyLabelComponent,
    WorkStatusComponent,
  ],
  template: `
    <h1 class="page-title">Registration</h1>
@if (loading() && !(settings())) {
      <app-skeleton kind="cards" [rows]="2" label="Loading registration settings…" />
    } @else if (loading()) {
      <mat-progress-bar mode="indeterminate" aria-label="Loading registration settings…" />
    }
    @if (loadError(); as le) {
      <app-state-panel [kind]="le.kind" [heading]="le.heading" [message]="le.message" [retryable]="le.retryable"
        [retrying]="loading()" (retry)="load()" />
    }
    <app-work-status [label]="working()" />
    @if (error()) {
      <p class="form-error" role="alert">{{ error() }}</p>
    }
    @if (settings(); as s) {
      <mat-card class="section-card">
        <mat-card-header>
          <mat-card-title>Status</mat-card-title>
        </mat-card-header>
        <mat-card-content>
          <p class="status-line">
            <span class="state-badge" [attr.data-state]="s.registrationState" data-testid="state">{{ stateLabel() }}</span>
          </p>
          <dl class="facts">
            <div><dt>Opens</dt><dd>{{ s.registrationOpensAt | ist }}</dd></div>
            <div><dt>Closes</dt><dd>{{ s.registrationClosesAt | ist }} <span class="muted">(accepted until the end of this minute)</span></dd></div>
            <div><dt>Mode</dt><dd>{{ s.registrationMode }}</dd></div>
            @if (s.modeReason) {
              <div><dt>Mode reason</dt><dd>{{ s.modeReason }}</dd></div>
            }
            <div><dt>Pricing</dt><dd>{{ s.pricingLocked ? 'Locked' : 'Not locked (required to open)' }}</dd></div>
          </dl>
          @if (closedPermanently()) {
            <p class="notice notice--final">Registration is closed permanently. Reopen it to change the window or take bookings again.</p>
          }
        </mat-card-content>
        <mat-card-actions class="action-row">
          @if (s.registrationMode === 'SCHEDULED') {
            <button mat-stroked-button type="button" (click)="pause()" [disabled]="busy()" data-testid="pause">Pause</button>
          }
          @if (s.registrationMode === 'PAUSED' || closedPermanently()) {
            <button mat-flat-button color="primary" type="button" (click)="reopen()" [disabled]="busy()" data-testid="reopen">
              Reopen
            </button>
          }
          @if (!closedPermanently()) {
            <button mat-stroked-button color="warn" type="button" (click)="closePermanently()" [disabled]="busy()" data-testid="close">
              Close permanently
            </button>
          }
        </mat-card-actions>
      </mat-card>

      <mat-card class="section-card">
        <mat-card-header>
          <mat-card-title>Registration window (IST)</mat-card-title>
          <mat-card-subtitle>Extend or reduce the window. Registrations are accepted from the opening time until the end of the closing minute (e.g. 23:59 accepts up to 23:59:59).</mat-card-subtitle>
        </mat-card-header>
        <form [formGroup]="windowForm" (ngSubmit)="saveWindow()">
          <mat-card-content class="form-grid">
            <mat-form-field appearance="outline">
              <mat-label>Opens at (IST)</mat-label>
              <input matInput type="datetime-local" formControlName="opensAt" />
            </mat-form-field>
            <mat-form-field appearance="outline">
              <mat-label>Closes at (IST)</mat-label>
              <input matInput type="datetime-local" formControlName="closesAt" />
              @if (err('closesAt')) {
                <mat-error>{{ err('closesAt') }}</mat-error>
              }
            </mat-form-field>
            <mat-form-field appearance="outline" class="span-2">
              <mat-label>Reason (recorded in the audit log)</mat-label>
              <input matInput formControlName="reason" maxlength="500" />
              @if (windowForm.controls.reason.hasError('required')) {
                <mat-error>A reason is required.</mat-error>
              }
            </mat-form-field>
          </mat-card-content>
          <mat-card-actions align="end">
            <button mat-flat-button color="primary" type="submit"
              [disabled]="windowForm.invalid || windowForm.pristine || busy() || closedPermanently()" data-testid="save-window">
              <app-busy [busy]="working() === 'Saving the registration window…'" busyText="Saving…">Save window</app-busy>
            </button>
          </mat-card-actions>
        </form>
      </mat-card>
    }
  `,
})
export class RegistrationSettingsComponent implements OnInit {
  private readonly api = inject(AdminApiService);
  private readonly fb = inject(FormBuilder);
  private readonly dialog = inject(MatDialog);
  private readonly snack = inject(MatSnackBar);

  readonly settings = signal<CampSettings | null>(null);
  readonly loading = signal(false);
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);
  readonly closedPermanently = computed(() => this.settings()?.registrationMode === 'CLOSED_PERMANENTLY');
  readonly stateLabel = computed(() => {
    const s = this.settings();
    return s ? STATE_LABELS[s.registrationState] : '';
  });

  readonly windowForm = this.fb.nonNullable.group({
    opensAt: ['', Validators.required],
    closesAt: ['', Validators.required],
    reason: ['', [Validators.required, Validators.maxLength(500)]],
  });

  ngOnInit(): void {
    this.load();
  }

  readonly loadError = signal<ErrorView | null>(null);
  /** Label of the change being saved (null when idle). */
  readonly working = signal<string | null>(null);

  load(): void {
    this.loading.set(true);
    this.loadError.set(null);
    this.api.getSettings().subscribe({
      next: (s) => this.apply(s),
      error: (e: unknown) => {
        this.loading.set(false);
        this.loadError.set(errorView(e, 'Registration settings'));
      },
    });
  }

  saveWindow(): void {
    const s = this.settings();
    if (!s || this.windowForm.invalid) {
      return;
    }
    const v = this.windowForm.getRawValue();
    this.run(
      this.api.updateRegistrationWindow({
        opensAt: inputToIstLocal(v.opensAt),
        closesAt: inputToIstLocal(v.closesAt),
        reason: v.reason.trim(),
        version: s.version,
      }),
      'Registration window saved.',
      true,
      'Saving the registration window…',
    );
  }

  pause(): void {
    this.ask({
      title: 'Pause registration',
      message: 'New registrations and payment attempts will be blocked until you reopen.',
      confirmLabel: 'Pause',
      requireReason: true,
    }, (reason, version) => this.api.pauseRegistration(reason, version), 'Registration paused.', 'Pausing registration…');
  }

  reopen(): void {
    this.ask({
      title: 'Reopen registration',
      message: this.closedPermanently()
        ? 'Registration was closed permanently. Reopening makes it open again whenever the window and pricing allow.'
        : 'Registration will be open again whenever the window and pricing allow.',
      confirmLabel: 'Reopen',
      requireReason: true,
    }, (reason, version) => this.api.reopenRegistration(reason, version), 'Registration reopened.', 'Reopening registration…');
  }

  closePermanently(): void {
    this.ask({
      title: 'Close registration permanently',
      message: 'Registration stops now. The window cannot be changed or paused until an admin reopens it.',
      confirmLabel: 'Close permanently',
      requireReason: true,
      acknowledgement: 'I understand new registrations stop immediately.',
      destructive: true,
    }, (reason, version) => this.api.closeRegistrationPermanently(reason, version), 'Registration closed permanently.',
      'Closing registration…');
  }

  err(field: string): string | null {
    return serverError(this.windowForm.get(field));
  }

  private ask(
    data: ReasonDialogData,
    action: (reason: string, version: number) => Observable<CampSettings>,
    done: string,
    label: string,
  ): void {
    this.dialog
      .open<ReasonDialogComponent, ReasonDialogData, string>(ReasonDialogComponent, { data, width: '480px', maxWidth: '95vw' })
      .afterClosed()
      .subscribe((reason) => {
        const s = this.settings();
        if (reason !== undefined && s) {
          this.run(action(reason, s.version), done, false, label);
        }
      });
  }

  private run(call: Observable<CampSettings>, done: string, fromWindowForm: boolean, label: string): void {
    if (this.busy()) {
      return;
    }
    this.busy.set(true);
    this.working.set(label);
    this.error.set(null);
    call.subscribe({
      next: (s) => {
        this.busy.set(false);
        this.working.set(null);
        this.apply(s);
        this.snack.open(done, 'OK', { duration: 3000 });
      },
      error: (e: unknown) => {
        this.busy.set(false);
        this.working.set(null);
        const message = applyServerErrors(fromWindowForm ? this.windowForm : null, e);
        this.error.set(e instanceof ApiError && e.status === 0 ? actionError(e) : message);
      },
    });
  }

  private apply(s: CampSettings): void {
    this.loading.set(false);
    this.settings.set(s);
    this.windowForm.reset({
      opensAt: istIsoToInput(s.registrationOpensAt),
      closesAt: istIsoToInput(s.registrationClosesAt),
      reason: '',
    });
    if (s.registrationMode === 'CLOSED_PERMANENTLY') {
      this.windowForm.disable();
    } else {
      this.windowForm.enable();
    }
  }
}
