import { Component, inject } from '@angular/core';
import { MatIconModule } from '@angular/material/icon';
import { TranslateModule } from '@ngx-translate/core';

import { CampStore } from '../core/camp.store';

/** Admin contact details for booking/payment questions (docs/03 §3, §4 step 7, §5). */
@Component({
  selector: 'app-help-contacts',
  standalone: true,
  imports: [TranslateModule, MatIconModule],
  template: `
    @if (camp(); as c) {
      @if (c.publicHelpPhone || c.publicHelpEmail) {
        <div class="help">
          <p class="help__title">{{ 'help.title' | translate }}</p>
          @if (c.publicHelpPhone) {
            <a class="help__item" [href]="'tel:' + c.publicHelpPhone"><mat-icon aria-hidden="true">call</mat-icon>{{ c.publicHelpPhone }}</a>
          }
          @if (c.publicHelpEmail) {
            <a class="help__item" [href]="'mailto:' + c.publicHelpEmail"><mat-icon aria-hidden="true">mail</mat-icon>{{ c.publicHelpEmail }}</a>
          }
        </div>
      }
    }
  `,
})
export class HelpContactsComponent {
  readonly camp = inject(CampStore).camp;
}
