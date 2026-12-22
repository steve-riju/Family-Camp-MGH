import { Component, input } from '@angular/core';
import { MatIconModule } from '@angular/material/icon';
import { TranslateModule } from '@ngx-translate/core';

import { CONTACTS, ContactGroup, telHref } from '../core/camp-info';

/**
 * Organiser contacts for booking, accommodation and payment questions (docs/03 §3, §4 step 7, §5).
 * `only` limits the list to some groups (the lookup page shows payment contacts for payment-status concerns).
 */
@Component({
  selector: 'app-help-contacts',
  standalone: true,
  imports: [TranslateModule, MatIconModule],
  template: `
    <div class="help">
      <p class="help__title">{{ (only() ? 'help.paymentTitle' : 'help.title') | translate }}</p>
      @for (g of groups(); track g) {
        <div class="help__group">
          <span class="help__label">{{ 'help.group.' + g | translate }}</span>
          @for (p of contacts[g]; track p) {
            <a class="help__item" [href]="tel(p)"><mat-icon aria-hidden="true">call</mat-icon>{{ p }}</a>
          }
        </div>
      }
      <div class="help__group">
        <span class="help__label">{{ 'help.email' | translate }}</span>
        <a class="help__item" [href]="'mailto:' + contacts.email"><mat-icon aria-hidden="true">mail</mat-icon>{{ contacts.email }}</a>
      </div>
    </div>
  `,
})
export class HelpContactsComponent {
  readonly only = input<ContactGroup[] | null>(null);
  readonly contacts = CONTACTS;

  groups(): ContactGroup[] {
    return this.only() ?? ['general', 'accommodation', 'payment'];
  }

  tel(phone: string): string {
    return telHref(phone);
  }
}
