import { ChangeDetectionStrategy, Component, DestroyRef, OnInit, computed, inject, input, output } from '@angular/core';
import { takeUntilDestroyed } from '@angular/core/rxjs-interop';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';

import { BusyLabelComponent } from './busy-label.component';
import { NetworkStatusService } from './network-status.service';

/** empty = nothing exists yet; no-results = a search or filter matched nothing; error / offline = a load failed. */
export type StateKind = 'empty' | 'no-results' | 'error' | 'offline' | 'info';

const ICONS: Record<StateKind, string> = {
  empty: 'inbox',
  'no-results': 'search_off',
  error: 'error_outline',
  offline: 'wifi_off',
  info: 'info',
};

/**
 * One consistent block for "nothing to show" and "could not load": what happened, what to do next, and an
 * optional retry. Extra actions (e.g. "Clear filters") are projected. Texts are passed in already translated
 * (public site) or in plain English (admin portal).
 */
@Component({
  selector: 'app-state-panel',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatButtonModule, MatIconModule, BusyLabelComponent],
  template: `
    <section class="state-panel" [attr.data-kind]="kind()" [attr.role]="alerting() ? 'alert' : 'status'">
      <mat-icon class="state-panel__icon" aria-hidden="true">{{ icon() || defaultIcon() }}</mat-icon>
      <div class="state-panel__body">
        <p class="state-panel__heading">{{ heading() }}</p>
        @if (message()) {
          <p class="state-panel__msg">{{ message() }}</p>
        }
        <div class="state-panel__actions">
          @if (showRetry()) {
            <button mat-stroked-button type="button" (click)="retry.emit()" [disabled]="retrying()">
              <app-busy [busy]="retrying()" [busyText]="retryingText()"><span class="state-panel__retry"><mat-icon aria-hidden="true">refresh</mat-icon>{{ retryLabel() }}</span></app-busy>
            </button>
          }
          <ng-content />
        </div>
      </div>
    </section>
  `,
})
export class StatePanelComponent implements OnInit {
  private readonly network = inject(NetworkStatusService);
  private readonly destroyRef = inject(DestroyRef);

  readonly kind = input<StateKind>('empty');
  readonly heading = input.required<string>();
  readonly message = input<string | null | undefined>(null);
  readonly icon = input<string | null>(null);
  /** Defaults to true for error/offline panels. */
  readonly retryable = input<boolean | undefined>(undefined);
  readonly retryLabel = input('Try again');
  readonly retryingText = input('Trying again…');
  readonly retrying = input(false);
  /** Re-run the (read-only) load automatically when the browser comes back online. */
  readonly retryOnReconnect = input(true);
  readonly retry = output<void>();

  readonly defaultIcon = computed(() => ICONS[this.kind()]);
  readonly alerting = computed(() => this.kind() === 'error' || this.kind() === 'offline');
  readonly showRetry = computed(() => this.retryable() ?? this.alerting());

  ngOnInit(): void {
    this.network.reconnected$.pipe(takeUntilDestroyed(this.destroyRef)).subscribe(() => {
      if (this.alerting() && this.showRetry() && this.retryOnReconnect() && !this.retrying()) {
        this.retry.emit();
      }
    });
  }
}
