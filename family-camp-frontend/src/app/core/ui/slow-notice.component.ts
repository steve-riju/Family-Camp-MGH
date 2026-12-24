import { ChangeDetectionStrategy, Component, effect, input, signal } from '@angular/core';

/**
 * Appears only when an operation has been running longer than `after` ms, so a slow connection never looks
 * like a frozen page. It does not cancel anything: the request keeps running and decides the outcome.
 * `<app-slow-notice [active]="saving()">Still saving… please keep this page open.</app-slow-notice>`
 */
@Component({
  selector: 'app-slow-notice',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    @if (shown() && active()) {
      <p class="slow-notice" role="status"><span class="slow-notice__dot" aria-hidden="true"></span><ng-content /></p>
    }
  `,
})
export class SlowNoticeComponent {
  readonly active = input(false);
  readonly after = input(8000);
  readonly shown = signal(false);

  constructor() {
    effect(
      (onCleanup) => {
        if (!this.active()) {
          this.shown.set(false);
          return;
        }
        const timer = setTimeout(() => this.shown.set(true), this.after());
        onCleanup(() => clearTimeout(timer));
      },
      { allowSignalWrites: true },
    );
  }
}
