import { Component, inject, signal } from '@angular/core';
import { FormControl, FormGroup, FormGroupDirective, ReactiveFormsModule, Validators } from '@angular/forms';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatFormFieldModule } from '@angular/material/form-field';
import { MatInputModule } from '@angular/material/input';
import { RouterLink } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';

import { isConnectionError } from '../../core/api/api-error.interceptor';
import { BusyLabelComponent } from '../../core/ui/busy-label.component';
import { SkeletonComponent } from '../../core/ui/skeleton.component';
import { SlowNoticeComponent } from '../../core/ui/slow-notice.component';
import { StatePanelComponent } from '../../core/ui/state-panel.component';
import { indianMobileValidator, maskMobile, normalizeIndianMobile } from '../core/indian-mobile';
import { PublicApiService } from '../core/public-api.service';
import { errorKey } from '../core/public-errors';
import { CampDatePipe } from '../core/public-format';
import { LookupBooking } from '../core/public.models';
import { HelpContactsComponent } from '../shell/help-contacts.component';

/** docs/03 §5 "Find my booking": mobile only, approved fields only, privacy notice shown first. */
@Component({
  selector: 'app-lookup',
  standalone: true,
  imports: [ReactiveFormsModule, MatCardModule, MatButtonModule, MatFormFieldModule, MatInputModule,
    TranslateModule, CampDatePipe, HelpContactsComponent, RouterLink, BusyLabelComponent, SkeletonComponent,
    SlowNoticeComponent, StatePanelComponent],
  template: `
    <div class="page">
    <h1 class="page-title">{{ 'lookup.title' | translate }}</h1>
    <p class="notice">{{ 'privacy.lookupNotice' | translate }} <a routerLink="/privacy">{{ 'legal.privacyTitle' | translate }}</a></p>
    <form [formGroup]="form" #f="ngForm" (ngSubmit)="search(f)" class="pub-lookup-form">
      <mat-form-field appearance="outline" class="full-width">
        <mat-label>{{ 'lookup.mobile' | translate }}</mat-label>
        <input matInput [formControl]="mobile" inputmode="tel" autocomplete="tel" maxlength="20" />
        <mat-error>{{ 'validation.mobile' | translate }}</mat-error>
      </mat-form-field>
      <button mat-flat-button color="primary" type="submit" [disabled]="busy()">
        <app-busy [busy]="busy()" [busyText]="'state.searching' | translate">{{ 'lookup.search' | translate }}</app-busy>
      </button>
    </form>
    @if (busy()) {
      <app-skeleton kind="cards" [rows]="1" [label]="'state.searching' | translate" />
      <app-slow-notice [active]="busy()">{{ 'state.slowGeneral' | translate }}</app-slow-notice>
    }
    @if (error() && !busy()) {
      <app-state-panel [kind]="error() === 'errors.OFFLINE' ? 'offline' : 'error'"
        [heading]="(error() === 'errors.OFFLINE' ? 'state.offlineTitle' : 'state.searchFailedTitle') | translate"
        [message]="error()! | translate" [retryable]="retryable()" [retryOnReconnect]="false"
        [retryLabel]="'errors.retry' | translate" [retryingText]="'state.searching' | translate" (retry)="search()" />
    }

    @if (results(); as list) {
      <p class="muted">{{ 'lookup.resultsFor' | translate: { mobile: searched() } }}</p>
      @if (!list.length) {
        <app-state-panel kind="no-results" [heading]="'state.noBookingsTitle' | translate" [message]="'lookup.noMatch' | translate" />
      }
      @for (b of list; track b.bookingReference) {
        <mat-card class="section-card">
          <mat-card-header>
            <mat-card-title class="pub-ref">{{ b.bookingReference }}</mat-card-title>
            <mat-card-subtitle>
              <span class="pill" [attr.data-state]="b.bookingStatus">{{ 'status.booking.' + b.bookingStatus | translate }}</span>
              <span class="chip">{{ 'status.payment.' + b.paymentStatus | translate }}</span>
            </mat-card-subtitle>
          </mat-card-header>
          <mat-card-content>
            @for (p of b.participants; track $index) {
              <div class="pub-lookup-person">
                <strong>{{ p.name }}</strong>
                <span class="muted">{{ p.church }}, {{ p.place }}</span>
                @for (n of p.accommodation; track n.nightDate) {
                  <span>
                    {{ 'review.nightShort' | translate: { night: (n.nightDate | campDate: 'dayMonth') } }} –
                    {{ 'accommodation.type.' + n.type | translate }}:
                    @if (n.allocationStatus === 'ALLOCATED') {
                      {{ n.building }}, {{ n.floor }}, {{ n.room }}
                    } @else {
                      {{ 'lookup.allocation.' + n.allocationStatus | translate }}
                    }
                  </span>
                }
              </div>
            }
          </mat-card-content>
        </mat-card>
      }
    }
    <app-help-contacts [only]="['payment']" />
    </div>
  `,
})
export class LookupComponent {
  private readonly api = inject(PublicApiService);

  readonly mobile = new FormControl('', [Validators.required, indianMobileValidator]);
  /** ngSubmit only fires with a form directive on <form>; a bare [formControl] does not provide one. */
  readonly form = new FormGroup({ mobile: this.mobile });
  readonly busy = signal(false);
  readonly error = signal<string | null>(null);
  readonly results = signal<LookupBooking[] | null>(null);
  readonly searched = signal('');
  /** Retry is offered for connection problems; validation or rate-limit answers need the person to act first. */
  readonly retryable = signal(false);

  search(formDir?: FormGroupDirective): void {
    const normalized = normalizeIndianMobile(this.mobile.value);
    if (this.mobile.invalid || !normalized) {
      this.mobile.markAsTouched();
      return;
    }
    if (this.busy()) {
      return;
    }
    this.busy.set(true);
    this.error.set(null);
    this.results.set(null);
    this.api.lookup(normalized).subscribe({
      next: (list) => {
        this.busy.set(false);
        this.results.set(list);
        this.searched.set(maskMobile(normalized));
        // do not keep the full number on screen (docs/10 §3.6); clear submitted state so no error shows
        if (formDir) { formDir.resetForm({ mobile: '' }); } else { this.mobile.reset(''); }
      },
      error: (e) => {
        this.busy.set(false);
        this.results.set(null);
        this.error.set(errorKey(e));
        this.retryable.set(isConnectionError(e));
      },
    });
  }
}
