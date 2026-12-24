import { Component, signal } from '@angular/core';
import { TestBed, fakeAsync, tick } from '@angular/core/testing';
import { provideNoopAnimations } from '@angular/platform-browser/animations';

import { BusyLabelComponent } from './busy-label.component';
import { SkeletonComponent } from './skeleton.component';
import { SlowNoticeComponent } from './slow-notice.component';
import { StatePanelComponent } from './state-panel.component';

@Component({
  standalone: true,
  imports: [BusyLabelComponent, SlowNoticeComponent, StatePanelComponent, SkeletonComponent],
  template: `
    <button type="button" [disabled]="busy()"><app-busy [busy]="busy()" busyText="Saving…">Save</app-busy></button>
    <app-slow-notice [active]="busy()" [after]="5000">Still saving</app-slow-notice>
    <app-state-panel [kind]="kind()" heading="Bookings couldn't be loaded" message="Try again." [retryOnReconnect]="auto()"
      (retry)="retries = retries + 1" />
    <app-skeleton kind="table" [rows]="3" [columns]="4" label="Loading bookings…" />
  `,
})
class HostComponent {
  readonly busy = signal(false);
  readonly kind = signal<'error' | 'empty' | 'offline'>('error');
  readonly auto = signal(true);
  retries = 0;
}

describe('feedback state components', () => {
  function setup() {
    TestBed.configureTestingModule({ imports: [HostComponent], providers: [provideNoopAnimations()] });
    const fixture = TestBed.createComponent(HostComponent);
    fixture.detectChanges();
    return { fixture, host: fixture.componentInstance, el: fixture.nativeElement as HTMLElement };
  }

  it('busy label: shows a spinner and progress text, keeps the idle label for a stable width', () => {
    const { fixture, host, el } = setup();
    expect(el.querySelector('.busy__spin')).toBeNull();
    host.busy.set(true);
    fixture.detectChanges();
    const button = el.querySelector('button')!;
    expect(button.disabled).toBeTrue();
    expect(el.querySelector('.busy__spin')).not.toBeNull();
    expect(button.textContent).toContain('Saving…');
    expect(el.querySelector('.busy__idle')!.getAttribute('aria-hidden')).toBe('true');
    expect(el.querySelector('[aria-live="polite"]')!.textContent).toContain('Saving…');
    host.busy.set(false);
    fixture.detectChanges();
    expect(el.querySelector('.busy__spin')).toBeNull();
    expect(button.disabled).toBeFalse();
  });

  it('slow notice: appears only after the delay and disappears when the work ends', fakeAsync(() => {
    const { fixture, host, el } = setup();
    host.busy.set(true);
    fixture.detectChanges();
    tick(4999);
    fixture.detectChanges();
    expect(el.textContent).not.toContain('Still saving');
    tick(1);
    fixture.detectChanges();
    expect(el.textContent).toContain('Still saving');
    host.busy.set(false);
    fixture.detectChanges();
    expect(el.textContent).not.toContain('Still saving');
  }));

  it('state panel: errors offer a retry and announce themselves; empty states do not', () => {
    const { fixture, host, el } = setup();
    const panel = () => el.querySelector('.state-panel')!;
    expect(panel().getAttribute('role')).toBe('alert');
    const retry = Array.from(panel().querySelectorAll('button')).find((b) => b.textContent?.includes('Try again'))!;
    retry.click();
    expect(host.retries).toBe(1);
    host.kind.set('empty');
    fixture.detectChanges();
    expect(panel().getAttribute('role')).toBe('status');
    expect(panel().querySelector('button')).toBeNull();
  });

  it('state panel: a failed load retries once the connection comes back (unless switched off)', () => {
    const { fixture, host } = setup();
    window.dispatchEvent(new Event('online'));
    expect(host.retries).toBe(1);
    host.auto.set(false);
    fixture.detectChanges();
    window.dispatchEvent(new Event('online'));
    expect(host.retries).toBe(1);
    host.auto.set(true);
    host.kind.set('empty');
    fixture.detectChanges();
    window.dispatchEvent(new Event('online'));
    expect(host.retries).toBe(1); // nothing failed, nothing to retry
  });

  it('skeleton: table shape with a screen-reader label', () => {
    const { el } = setup();
    expect(el.querySelectorAll('.skel__tr').length).toBe(4); // header + 3 rows
    expect(el.querySelector('.skel')!.textContent).toContain('Loading bookings…');
  });
});
