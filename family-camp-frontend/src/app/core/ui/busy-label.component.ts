import { ChangeDetectionStrategy, Component, input } from '@angular/core';

/**
 * Button content that shows an inline spinner and a progress label while an action runs, e.g.
 * `<button mat-flat-button [disabled]="saving()"><app-busy [busy]="saving()" busyText="Saving…">Save</app-busy></button>`.
 * The button itself must still be disabled by the caller; the server stays the guard against duplicates.
 * The idle label stays in the layout (hidden) so the button does not change width.
 */
@Component({
  selector: 'app-busy',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <span class="busy" [class.is-busy]="busy()">
      <span class="busy__idle" [attr.aria-hidden]="busy() ? 'true' : null"><ng-content /></span>
      @if (busy()) {
        <span class="busy__active"><span class="busy__spin" aria-hidden="true"></span>{{ busyText() }}</span>
      }
    </span>
    <span class="cdk-visually-hidden" aria-live="polite">{{ busy() ? busyText() : '' }}</span>
  `,
})
export class BusyLabelComponent {
  readonly busy = input(false);
  readonly busyText = input('Working…');
}
