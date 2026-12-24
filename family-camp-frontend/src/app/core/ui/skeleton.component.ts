import { ChangeDetectionStrategy, Component, computed, input } from '@angular/core';

export type SkeletonKind = 'lines' | 'table' | 'cards' | 'form' | 'stats';

/**
 * Placeholder shaped like the content that is loading, so the page has structure at once and does not jump
 * when data arrives. Hidden from screen readers; the label is announced instead.
 */
@Component({
  selector: 'app-skeleton',
  standalone: true,
  changeDetection: ChangeDetectionStrategy.OnPush,
  template: `
    <div class="skel" [attr.data-kind]="kind()" role="status" aria-live="polite">
      <span class="cdk-visually-hidden">{{ label() }}</span>
      <div aria-hidden="true">
        @switch (kind()) {
          @case ('table') {
            <div class="skel__table">
              <div class="skel__tr skel__tr--head">
                @for (c of cols(); track c) { <span class="skel__bar"></span> }
              </div>
              @for (r of rowList(); track r) {
                <div class="skel__tr">
                  @for (c of cols(); track c) { <span class="skel__bar" [style.width.%]="width(r, c)"></span> }
                </div>
              }
            </div>
          }
          @case ('cards') {
            @for (r of rowList(); track r) {
              <div class="skel__card">
                <span class="skel__bar skel__bar--title"></span>
                <span class="skel__bar" style="width: 90%"></span>
                <span class="skel__bar" [style.width.%]="width(r, 1)"></span>
              </div>
            }
          }
          @case ('form') {
            @for (r of rowList(); track r) {
              <div class="skel__field"><span class="skel__bar skel__bar--label"></span><span class="skel__box"></span></div>
            }
          }
          @case ('stats') {
            <div class="skel__stats">
              @for (r of rowList(); track r) {
                <div class="skel__card"><span class="skel__bar skel__bar--label"></span><span class="skel__bar skel__bar--big"></span></div>
              }
            </div>
          }
          @default {
            @for (r of rowList(); track r) { <span class="skel__bar skel__line" [style.width.%]="width(r, 0)"></span> }
          }
        }
      </div>
    </div>
  `,
})
export class SkeletonComponent {
  readonly kind = input<SkeletonKind>('lines');
  readonly rows = input(4);
  readonly columns = input(5);
  /** Announced to screen readers, e.g. "Loading bookings…". */
  readonly label = input('Loading…');

  readonly rowList = computed(() => Array.from({ length: Math.max(1, this.rows()) }, (_, i) => i));
  readonly cols = computed(() => Array.from({ length: Math.max(1, this.columns()) }, (_, i) => i));

  /** Varied but stable widths so placeholders read as text, not a grid of identical blocks. */
  width(row: number, col: number): number {
    return 55 + ((row * 7 + col * 13) % 40);
  }
}
