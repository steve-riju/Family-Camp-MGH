import { ChangeDetectionStrategy, Component, input } from '@angular/core';

/**
 * Section-level "loading" mark: three kolam dots pulsing in turn, with a label saying what is loading.
 * Use for loads that have no meaningful skeleton shape (a dialog body, a short status check).
 */
@Component({
  selector: 'app-pulse-loader',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="pulse-loader" role="status" aria-live="polite">
      <span class="pulse-loader__dots" aria-hidden="true"><i></i><i></i><i></i></span>
      <span class="pulse-loader__label">{{ label() }}</span>
    </div>
  `,
})
export class PulseLoaderComponent {
  readonly label = input('Loading…');
}
