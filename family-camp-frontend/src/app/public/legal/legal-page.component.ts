import { HttpClient } from '@angular/common/http';
import { Component, OnInit, computed, inject, input, signal } from '@angular/core';
import { MatIconModule } from '@angular/material/icon';
import { NgTemplateOutlet } from '@angular/common';
import { TranslateModule } from '@ngx-translate/core';

import { SkeletonComponent } from '../../core/ui/skeleton.component';
import { StatePanelComponent } from '../../core/ui/state-panel.component';

import { LanguageService } from '../../core/i18n/language.service';
import { Block, Inline, parseLegal } from './legal-markdown';

/**
 * Privacy notice and cancellation/refund policy (docs/03 §3 item 9). The organisers' text lives in
 * public/legal/<doc>.md so it can be edited without code changes. English only until a reviewed Tamil version exists.
 */
@Component({
  selector: 'app-legal-page',
  standalone: true,
  imports: [MatIconModule, TranslateModule, NgTemplateOutlet, SkeletonComponent, StatePanelComponent],
  template: `
    <div class="page legal">
      @if (loading() && !failed()) { <app-skeleton kind="lines" [rows]="8" [label]="'state.loadingPage' | translate" /> }
      @if (failed()) {
        <app-state-panel kind="error" [heading]="'state.loadTitle' | translate" [message]="'legal.loadError' | translate"
          [retryLabel]="'errors.retry' | translate" [retryingText]="'state.retrying' | translate" [retrying]="loading()" (retry)="load()" />
      }
      @if (tamil()) { <p class="notice" lang="ta">{{ 'legal.englishOnly' | translate }}</p> }

      @if (blocks().length) {
        <article lang="en">
          @for (b of blocks(); track $index) {
            @switch (b.kind) {
              @case ('h1') { <h1 class="legal__title"><ng-container *ngTemplateOutlet="inl; context: { $implicit: b.lines[0] }" /></h1> }
              @case ('h2') { <h2 class="legal__h2" [id]="b.id"><ng-container *ngTemplateOutlet="inl; context: { $implicit: b.lines[0] }" /></h2> }
              @case ('h3') { <h3 class="legal__h3"><ng-container *ngTemplateOutlet="inl; context: { $implicit: b.lines[0] }" /></h3> }
              @case ('p') {
                <p>@for (l of b.lines; track $index) { @if (!$first) { <br /> }<ng-container *ngTemplateOutlet="inl; context: { $implicit: l }" /> }</p>
              }
              @case ('ul') { <ul>@for (i of b.items; track $index) { <li><ng-container *ngTemplateOutlet="inl; context: { $implicit: i }" /></li> }</ul> }
              @case ('ol') { <ol>@for (i of b.items; track $index) { <li><ng-container *ngTemplateOutlet="inl; context: { $implicit: i }" /></li> }</ol> }
              @case ('hr') { <hr /> }
            }
            @if ($index === contentsAfter()) {
              <nav class="legal__toc pub-no-print" [attr.aria-label]="'legal.contents' | translate">
                <p class="legal__toc-title">{{ 'legal.contents' | translate }}</p>
                <ul>@for (h of headings(); track h.id) { <li><a [href]="'#' + h.id" (click)="jump($event, h.id)">{{ h.title }}</a></li> }</ul>
              </nav>
            }
          }
        </article>
        <button type="button" class="legal__print pub-no-print" (click)="print()"><mat-icon aria-hidden="true">print</mat-icon>{{ 'legal.print' | translate }}</button>
      }
    </div>

    <ng-template #inl let-parts>@for (s of asInline(parts); track $index) { @if (s.bold) { <strong>{{ s.text }}</strong> } @else { {{ s.text }} } }</ng-template>
  `,
})
export class LegalPageComponent implements OnInit {
  /** From route data: privacy-notice | refund-policy. */
  readonly doc = input.required<string>();
  private readonly http = inject(HttpClient);
  private readonly language = inject(LanguageService);

  readonly blocks = signal<Block[]>([]);
  readonly loading = signal(true);
  readonly failed = signal(false);
  readonly tamil = computed(() => this.language.current() === 'ta');
  readonly headings = computed(() =>
    this.blocks().flatMap((b) => (b.kind === 'h2' ? [{ id: b.id, title: b.title }] : [])));
  /** Contents go after the dates, just before the first section. */
  readonly contentsAfter = computed(() => this.blocks().findIndex((b) => b.kind === 'h2') - 1);

  ngOnInit(): void {
    this.load();
  }

  load(): void {
    this.loading.set(true);
    this.http.get(`/legal/${this.doc()}.md`, { responseType: 'text' }).subscribe({
      next: (text) => {
        this.blocks.set(parseLegal(text));
        this.failed.set(false);
        this.loading.set(false);
      },
      error: () => {
        this.loading.set(false);
        this.failed.set(true);
      },
    });
  }

  asInline(parts: Inline[]): Inline[] {
    return parts;
  }

  jump(event: Event, id: string): void {
    event.preventDefault();
    document.getElementById(id)?.scrollIntoView({ behavior: 'smooth', block: 'start' });
  }

  print(): void {
    window.print();
  }
}
