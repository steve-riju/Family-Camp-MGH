import { Component, computed, input, output } from '@angular/core';
import { TranslateModule } from '@ngx-translate/core';

import { StatePanelComponent } from '../../core/ui/state-panel.component';

/**
 * Failed page load on the public site: explains what went wrong (by translation key) and offers a retry.
 * Offline failures retry automatically when the connection returns (reads only; never a form submit).
 */
@Component({
  selector: 'app-load-error',
  standalone: true,
  imports: [TranslateModule, StatePanelComponent],
  template: `
    <app-state-panel [kind]="offline() ? 'offline' : 'error'"
      [heading]="(offline() ? 'state.offlineTitle' : 'state.loadTitle') | translate"
      [message]="(messageKey() | translate) + (offline() ? ' ' + ('state.offlineAuto' | translate) : '')"
      [retryLabel]="'errors.retry' | translate" [retryingText]="'state.retrying' | translate"
      [retrying]="retrying()" (retry)="retry.emit()" />
  `,
})
export class LoadErrorComponent {
  readonly messageKey = input.required<string>();
  readonly retrying = input(false);
  readonly retry = output<void>();
  readonly offline = computed(() => this.messageKey() === 'errors.OFFLINE');
}
