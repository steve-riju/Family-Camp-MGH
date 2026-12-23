import { Component, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressBarModule } from '@angular/material/progress-bar';
import { ActivatedRoute, Router } from '@angular/router';

/** Reached when the session could not be checked because the server was unreachable (not a sign-out). */
@Component({
  selector: 'app-admin-unavailable',
  standalone: true,
  imports: [MatButtonModule, MatIconModule, MatProgressBarModule],
  template: `
    <main class="admin-login">
      <section class="admin-login__card conn-card" aria-labelledby="conn-title">
        @if (busy()) {
          <mat-progress-bar mode="indeterminate" />
        }
        <mat-icon class="conn-card__icon" aria-hidden="true">cloud_off</mat-icon>
        <h1 id="conn-title" class="conn-card__title">Can't reach the server</h1>
        <p>We're unable to connect to the booking server right now. Please check your internet connection and try again.</p>
        <p class="muted">You have not been signed out. If the server is back, you will continue where you left off.</p>
        <button mat-flat-button color="primary" type="button" (click)="retry()" [disabled]="busy()">Try again</button>
      </section>
    </main>
  `,
})
export class AdminUnavailableComponent {
  private readonly router = inject(Router);
  private readonly route = inject(ActivatedRoute);
  readonly busy = signal(false);

  retry(): void {
    const url = this.route.snapshot.queryParamMap.get('returnUrl') ?? '';
    const safe = url.startsWith('/admin') && !url.startsWith('/admin/unavailable') && !url.startsWith('//') ? url : '/admin';
    this.busy.set(true);
    void this.router.navigateByUrl(safe).finally(() => this.busy.set(false));
  }
}
