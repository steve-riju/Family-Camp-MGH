import { Component, OnInit, inject, signal } from '@angular/core';
import { MatButtonModule } from '@angular/material/button';
import { MatCardModule } from '@angular/material/card';
import { MatIconModule } from '@angular/material/icon';
import { MatProgressBarModule } from '@angular/material/progress-bar';

import { AdminApiService } from '../core/admin-api.service';
import { InventorySummary, PoolSummary } from '../core/admin.models';
import { applyServerErrors } from '../core/format';
import { SkeletonComponent } from '../../core/ui/skeleton.component';
import { StatePanelComponent } from '../../core/ui/state-panel.component';
import { ErrorView, errorView } from '../core/error-view';
import { BusyLabelComponent } from '../../core/ui/busy-label.component';

const POOL_LABELS: Record<string, string> = {
  'BED/FAMILY': 'Beds (family rooms)',
  'MAT/MALE': "Mats – men's dorm",
  'MAT/FEMALE': "Mats – women's dorm",
};

/** Night-wise inventory (docs/06 §7): available = total − held − paid-unallocated − allocated (backend values). */
@Component({
  selector: 'app-inventory',
  standalone: true,
  imports: [MatCardModule, MatButtonModule, MatIconModule, MatProgressBarModule, SkeletonComponent, StatePanelComponent,
    BusyLabelComponent],
  template: `
    <div class="page-header">
      <h1 class="page-title">Inventory</h1>
      <button mat-stroked-button type="button" (click)="load()" [disabled]="loading()">
        <app-busy [busy]="loading()" busyText="Refreshing…"><mat-icon>refresh</mat-icon> Refresh</app-busy>
      </button>
    </div>
@if (loading() && !(summary())) {
      <app-skeleton kind="cards" [rows]="2" label="Loading inventory…" />
    } @else if (loading()) {
      <mat-progress-bar mode="indeterminate" aria-label="Loading inventory…" />
    }
    @if (loadError(); as le) {
      <app-state-panel [kind]="le.kind" [heading]="le.heading" [message]="le.message" [retryable]="le.retryable"
        [retrying]="loading()" (retry)="load()" />
    }
    @if (summary(); as s) {
      @if (!s.consistent) {
        <p class="notice notice--final" data-testid="inconsistent">
          Inventory totals do not match the configured room stock. Please report this to the technical team.
        </p>
      }
      <div class="night-grid">
        @for (n of s.nights; track n.nightDate) {
          <mat-card class="section-card">
            <mat-card-header>
              <mat-card-title>Night of {{ nightLabel(n.nightDate) }}</mat-card-title>
            </mat-card-header>
            <mat-card-content>
              <div class="table-scroll">
                <table class="data-table">
                  <thead>
                    <tr><th>Pool</th><th>Total</th><th>Held</th><th>Paid, awaiting room</th><th>Allocated</th><th>Available</th></tr>
                  </thead>
                  <tbody>
                    @for (p of n.pools; track p.type + p.pool) {
                      <tr [class.warn-row]="!p.consistent">
                        <td>{{ poolLabel(p) }}</td>
                        <td>{{ p.total }}</td>
                        <td>{{ p.held }}</td>
                        <td>{{ p.paidUnallocated }}</td>
                        <td>{{ p.allocated }}</td>
                        <td><strong>{{ p.available }}</strong></td>
                      </tr>
                    }
                  </tbody>
                </table>
              </div>
            </mat-card-content>
          </mat-card>
        }
      </div>
    }
  `,
})
export class InventoryComponent implements OnInit {
  private readonly api = inject(AdminApiService);

  readonly summary = signal<InventorySummary | null>(null);
  readonly loading = signal(false);
  readonly loadError = signal<ErrorView | null>(null);
  readonly error = signal<string | null>(null);

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    this.loading.set(true);
    this.loadError.set(null);
    this.api.getInventorySummary().subscribe({
      next: (s) => {
        this.loading.set(false);
        this.summary.set(s);
      },
      error: (e: unknown) => {
        this.loading.set(false);
        this.loadError.set(errorView(e, 'Inventory'));
      },
    });
  }

  poolLabel(p: PoolSummary): string {
    return POOL_LABELS[`${p.type}/${p.pool}`] ?? `${p.type} ${p.pool}`;
  }

  nightLabel(date: string): string {
    const [y, m, d] = date.split('-').map(Number);
    const months = ['Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun', 'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec'];
    return `${d} ${months[m - 1]} ${y}`;
  }
}
