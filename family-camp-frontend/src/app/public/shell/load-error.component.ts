import { Component, computed, input, output } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { TranslateModule } from '@ngx-translate/core';

const CONNECTION_KEYS = ['errors.OFFLINE', 'errors.NETWORK_ERROR', 'errors.TIMEOUT', 'errors.SERVICE_UNAVAILABLE'];

/** Failed page load: explains what went wrong (by translation key) and offers a retry. */
@Component({
  selector: 'app-load-error',
  standalone: true,
  imports: [MatButtonModule, MatIconModule, TranslateModule],
  template: `
    <section class="load-error" role="alert">
      <mat-icon class="load-error__icon" aria-hidden="true">{{ icon() }}</mat-icon>
      <p class="load-error__msg">{{ messageKey() | translate }}</p>
      <button mat-flat-button class="cta" type="button" (click)="retry.emit()">
        <mat-icon>refresh</mat-icon> {{ 'errors.retry' | translate }}
      </button>
    </section>
  `,
})
export class LoadErrorComponent {
  readonly messageKey = input.required<string>();
  readonly retry = output<void>();
  readonly icon = computed(() =>
    this.messageKey() === 'errors.OFFLINE' ? 'wifi_off' : CONNECTION_KEYS.includes(this.messageKey()) ? 'cloud_off' : 'error_outline',
  );
}
