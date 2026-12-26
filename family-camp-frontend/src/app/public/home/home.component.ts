import { AfterViewInit, Component, ElementRef, OnDestroy, OnInit, computed, inject, signal, viewChild } from '@angular/core';
import { MatIconModule } from '@angular/material/icon';
import { RouterLink } from '@angular/router';
import { TranslateModule } from '@ngx-translate/core';
import { catchError, forkJoin, of } from 'rxjs';

import { DomSanitizer } from '@angular/platform-browser';

import { SPEAKERS, VENUE } from '../core/camp-info';
import { CampStore } from '../core/camp.store';
import { PublicApiService } from '../core/public-api.service';
import { errorKey } from '../core/public-errors';
import { CampDatePipe, InrPipe, IstDateTimePipe, nextDay } from '../core/public-format';
import { PoolAvailability, PublicPricing } from '../core/public.models';
import { KolamComponent } from '../shell/kolam.component';
import { LoadErrorComponent } from '../shell/load-error.component';
import { SkeletonComponent } from '../../core/ui/skeleton.component';

/** docs/03 §3 landing page. */
@Component({
  selector: 'app-home',
  standalone: true,
  imports: [RouterLink, MatIconModule, SkeletonComponent, TranslateModule, InrPipe, CampDatePipe, IstDateTimePipe,
    KolamComponent, LoadErrorComponent],
  template: `
    <section class="hero">
      <div class="hero__inner">
        <app-kolam class="hero__kolam" />
        <div class="hero__text">
          <p class="hero__host">{{ 'home.host' | translate }}</p>
          <h1 class="hero__title">{{ 'home.heading' | translate }}</h1>
          @if (camp(); as c) {
            <p class="hero__dates">{{ c.eventDates[0] | campDate: 'dayMonth' }} – {{ c.eventDates[c.eventDates.length - 1] | campDate }}</p>
            <p class="hero__status">
              <span class="pill" [attr.data-state]="c.registrationStatus">{{ 'status.registration.' + c.registrationStatus | translate }}</span>
            </p>
            @if (c.registrationOpen) {
              <a routerLink="/register" class="btn btn--turmeric btn--large">{{ 'home.register' | translate }}</a>
              <p class="hero__note">{{ 'home.window' | translate: { opens: (c.registrationOpensAt | istDateTime), closes: (c.registrationClosesAt | istDateTime) } }}</p>
            } @else {
              <p class="hero__note">{{ 'home.closedNotice.' + c.registrationStatus | translate }}</p>
            }
          } @else if (!error()) {
            <p class="hero__dates hero__dates--wait" aria-hidden="true"></p>
          }
          <a routerLink="/booking/lookup" class="hero__link">{{ 'nav.lookupLong' | translate }}</a>
        </div>
      </div>
    </section>

    <div class="page">
      <section class="block" aria-labelledby="speakers-title">
        <h2 class="block__title" id="speakers-title">{{ 'home.speakers.title' | translate }}</h2>
        <ul class="speakers">
          @for (s of speakers; track s.id) {
            <li class="speaker">
              <span class="speaker__mark" aria-hidden="true"><span>{{ s.initials }}</span></span>
              <span class="speaker__text">
                <span class="speaker__name">{{ 'home.speakers.' + s.id + '.name' | translate }}</span>
                <span class="speaker__place"><mat-icon aria-hidden="true">place</mat-icon>{{ 'home.speakers.' + s.id + '.place' | translate }}</span>
              </span>
            </li>
          }
        </ul>
      </section>

      <section class="block gift-cta" aria-labelledby="gift-title" data-testid="gift-cta">
        <div class="gift-cta__text">
          <h2 class="block__title" id="gift-title">{{ 'home.gift.title' | translate }}</h2>
          <p>{{ 'home.gift.text' | translate }}</p>
        </div>
        <a routerLink="/gift-offering" class="btn btn--turmeric gift-cta__btn">
          <mat-icon aria-hidden="true">volunteer_activism</mat-icon>{{ 'home.gift.button' | translate }}
        </a>
      </section>

      @if (!camp() && !error()) {
        <div class="block"><app-skeleton kind="cards" [rows]="3" [label]="'state.loadingCamp' | translate" /></div>
      }
      @if (error()) {
        <div class="block"><app-load-error [messageKey]="error()!" [retrying]="retrying()" (retry)="reload()" /></div>
      }
      @if (camp(); as c) {
        @if (c.registrationOpen) {
          <section class="block">
            <h2 class="block__title">{{ 'home.how.title' | translate }}</h2>
            <ol class="steps">
              <li><strong>{{ 'home.how.people' | translate }}</strong><span>{{ 'home.how.peopleText' | translate }}</span></li>
              <li><strong>{{ 'home.how.stay' | translate }}</strong><span>{{ 'home.how.stayText' | translate }}</span></li>
              <li><strong>{{ 'home.how.pay' | translate }}</strong><span>{{ 'home.how.payText' | translate }}</span></li>
            </ol>
          </section>
        }

        @if (pricing(); as p) {
          @if (p.published) {
            <section class="block">
              <h2 class="block__title">{{ 'home.fees' | translate }}</h2>
              <ul class="price-list">
                <li><span>{{ 'home.adultFee' | translate: { age: c.childMaxAge + 1 } }}</span><b>{{ p.adultRegistrationFee | inr }}</b></li>
                <li><span>{{ 'home.childFee' | translate: { age: c.childMaxAge } }}</span><b>{{ p.childRegistrationFee | inr }}</b></li>
              </ul>
              <h3 class="block__subtitle">{{ 'home.accommodationPerNight' | translate }}</h3>
              <ul class="price-list">
                @for (r of rates(); track r.key) {
                  <li>
                    <span>
                      {{ 'accommodation.type.' + r.key | translate }}
                      @if (r.rate.subsidyPerNight > 0) {
                        <small class="price-list__was">{{ 'home.afterSubsidy' | translate: { gross: (r.rate.grossPerNight | inr), subsidy: (r.rate.subsidyPerNight | inr) } }}</small>
                      }
                    </span>
                    <b>{{ r.rate.participantPerNight | inr }}</b>
                  </li>
                }
              </ul>
              <p class="fine">{{ 'home.feeNote' | translate }}</p>
            </section>
          }
        }

        @if (nights().length) {
          <section class="block">
            <h2 class="block__title">{{ 'home.availability' | translate }}</h2>
            <div class="nights">
              @for (n of nights(); track n.night) {
                <div class="night">
                  <h3 class="night__title">{{ 'accommodation.nightLabel' | translate: { night: (n.night | campDate: 'dayMonth'), morning: (n.morning | campDate: 'dayMonth') } }}</h3>
                  <ul class="night__pools">
                    @for (a of n.pools; track a.pool + a.type) {
                      <li [class.is-full]="!a.available">
                        <span>{{ 'accommodation.pool.' + a.type + '_' + a.pool | translate }}</span>
                        <span class="pill" [attr.data-state]="a.available ? 'OPEN' : 'CLOSED'">{{ (a.available ? 'availability.available' : 'availability.soldOut') | translate }}</span>
                      </li>
                    }
                  </ul>
                </div>
              }
            </div>
            <p class="fine">{{ 'home.availabilityNote' | translate }}</p>
          </section>
        }
      }

      <section class="block venue" #venueBlock>
        <h2 class="block__title">{{ 'home.venue.title' | translate }}</h2>
        <p class="venue__name"><mat-icon aria-hidden="true">place</mat-icon><span><b>{{ venue.name }}</b>, {{ venue.place }}</span></p>
        <!-- QA D-15: the Google Maps embed (about 20 requests) is created only when the section nears the screen. -->
        @if (showMap()) {
          <iframe class="venue__map" [src]="mapUrl" loading="lazy" referrerpolicy="strict-origin-when-cross-origin" allowfullscreen
                  [title]="'home.venue.mapTitle' | translate: { venue: venue.name + ', ' + venue.place }"></iframe>
        } @else {
          <div class="venue__map" aria-hidden="true"></div>
        }
        <a class="venue__link" [href]="venue.mapLink" target="_blank" rel="noopener">
          <mat-icon aria-hidden="true">open_in_new</mat-icon>{{ 'home.venue.openMap' | translate }}
        </a>
      </section>

      <section class="block block--quiet">
        <h2 class="block__title">{{ 'home.policies' | translate }}</h2>
        <p>{{ 'privacy.lookupNotice' | translate }}</p>
        <p class="legal-links">
          <a routerLink="/privacy">{{ 'legal.privacyTitle' | translate }}</a>
          <a routerLink="/refund-policy">{{ 'legal.refundTitle' | translate }}</a>
        </p>
      </section>
    </div>
  `,
})
export class HomeComponent implements OnInit, AfterViewInit, OnDestroy {
  private readonly api = inject(PublicApiService);
  readonly venue = VENUE;
  readonly speakers = SPEAKERS;
  readonly showMap = signal(false);
  private readonly venueBlock = viewChild<ElementRef<HTMLElement>>('venueBlock');
  private mapObserver: IntersectionObserver | null = null;
  /** A fixed Google Maps embed URL from camp-info.ts, never user input. */
  readonly mapUrl = inject(DomSanitizer).bypassSecurityTrustResourceUrl(VENUE.mapEmbedUrl);
  private readonly campStore = inject(CampStore);

  readonly camp = this.campStore.camp;
  readonly pricing = signal<PublicPricing | null>(null);
  readonly availability = signal<PoolAvailability[]>([]);
  readonly loadError = signal<string | null>(null);
  readonly retrying = signal(false);
  readonly error = computed(() => this.loadError() ?? this.campStore.error());

  readonly rates = computed(() => {
    const p = this.pricing();
    return p?.bed && p.mat ? [{ key: 'BED', rate: p.bed }, { key: 'MAT', rate: p.mat }] : [];
  });

  readonly nights = computed(() => {
    const byNight = new Map<string, PoolAvailability[]>();
    for (const a of this.availability()) {
      byNight.set(a.nightDate, [...(byNight.get(a.nightDate) ?? []), a]);
    }
    return [...byNight.entries()].map(([night, pools]) => ({ night, morning: nextDay(night), pools }));
  });

  ngOnInit(): void {
    this.reload();
  }

  ngAfterViewInit(): void {
    const el = this.venueBlock()?.nativeElement;
    if (!el || typeof IntersectionObserver === 'undefined') {
      this.showMap.set(true);
      return;
    }
    this.mapObserver = new IntersectionObserver((entries) => {
      if (entries.some((e) => e.isIntersecting)) {
        this.showMap.set(true);
        this.mapObserver?.disconnect();
      }
    }, { rootMargin: '300px 0px' });
    this.mapObserver.observe(el);
  }

  ngOnDestroy(): void {
    this.mapObserver?.disconnect();
  }

  reload(): void {
    this.retrying.set(!!this.error());
    this.campStore.load().subscribe();
    forkJoin({
      pricing: this.api.pricing(),
      availability: this.api.availability().pipe(catchError(() => of([] as PoolAvailability[]))),
    }).subscribe({
      next: ({ pricing, availability }) => {
        this.retrying.set(false);
        this.loadError.set(null);
        this.pricing.set(pricing);
        this.availability.set(availability);
      },
      error: (e) => {
        this.retrying.set(false);
        this.loadError.set(errorKey(e));
      },
    });
  }
}
