import { ChangeDetectionStrategy, Component, input } from '@angular/core';
import { MatProgressBarModule } from '@angular/material/progress-bar';

/**
 * Sticky bar for a save that runs after a dialog has closed (e.g. "Recording collection…"), so the result of
 * the click stays visible while the server works. Shows nothing when `label` is null.
 */
@Component({
  selector: 'app-work-status',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  imports: [MatProgressBarModule],
  template: `
    @if (label(); as l) {
      <div class="work-status" role="status" aria-live="polite">
        <mat-progress-bar mode="indeterminate" />
        <span class="work-status__label"><span class="busy__spin" aria-hidden="true"></span>{{ l }}</span>
      </div>
    }
  `,
})
export class WorkStatusComponent {
  readonly label = input<string | null>(null);
}
