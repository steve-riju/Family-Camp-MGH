import { TestBed } from '@angular/core/testing';
import { ActivatedRouteSnapshot, Router, RouterStateSnapshot, UrlTree, provideRouter } from '@angular/router';
import { Observable, of } from 'rxjs';

import { adminAuthGuard } from './admin-auth.guard';
import { AdminAuthService } from './admin-auth.service';

describe('adminAuthGuard', () => {
  function run(meResult: unknown, authenticated = false): unknown {
    TestBed.configureTestingModule({
      providers: [
        provideRouter([]),
        { provide: AdminAuthService, useValue: { isAuthenticated: () => authenticated, me: () => of(meResult) } },
      ],
    });
    let outcome: unknown;
    TestBed.runInInjectionContext(() => {
      const result = adminAuthGuard({} as ActivatedRouteSnapshot, { url: '/admin/pricing' } as RouterStateSnapshot);
      (result as Observable<unknown>).subscribe((v) => (outcome = v));
    });
    return outcome;
  }

  it('allows an existing session', () => {
    expect(run(null, true)).toBeTrue();
  });

  it('allows when the server confirms the session', () => {
    expect(run({ id: 1, username: 'a', displayName: 'A' })).toBeTrue();
  });

  it('redirects to the login page with the return URL otherwise', () => {
    const outcome = run(null) as UrlTree;
    const router = TestBed.inject(Router);
    expect(router.serializeUrl(outcome)).toBe('/admin/login?returnUrl=%2Fadmin%2Fpricing');
  });
});
