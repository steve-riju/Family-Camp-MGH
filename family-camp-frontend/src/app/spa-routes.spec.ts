import { Route } from '@angular/router';

import { PUBLIC_ROUTES } from './public/public.routes';

/**
 * QA D-13: Cloudflare Pages answers unknown paths with 404.html (HTTP 404), so every real public route must be
 * rewritten to the app shell ("/") in public/_redirects, or it would be served with a 404 status.
 */
describe('public/_redirects', () => {
  let rules: { from: string; to: string; status: string }[] = [];

  beforeAll(async () => {
    const text = await (await fetch('/_redirects')).text();
    rules = text
      .split('\n')
      .map((l) => l.trim())
      .filter((l) => l && !l.startsWith('#'))
      .map((l) => {
        const [from, to, status] = l.split(/\s+/);
        return { from, to, status };
      });
  });

  function covered(path: string): boolean {
    return rules.some((r) => r.to === '/' && r.status === '200'
      && (r.from === path || (r.from.endsWith('/*') && path.startsWith(r.from.slice(0, -1)))));
  }

  it('rewrites every public route (and the admin area) with HTTP 200', () => {
    const children: Route[] = PUBLIC_ROUTES[0].children ?? [];
    const paths = children.map((c) => c.path ?? '').filter((p) => p !== '' && p !== '**');
    expect(paths.length).toBeGreaterThan(5);
    for (const path of paths) {
      const sample = '/' + path.replace(/:[^/]+/g, 'FC27-ABC123');
      expect(covered(sample)).withContext(sample).toBeTrue();
    }
    expect(covered('/admin')).toBeTrue();
    expect(covered('/admin/bookings/FC27-ABC123')).toBeTrue();
  });

  it('does not rewrite unknown paths, the API, or backend-only URLs', () => {
    for (const path of ['/some/random/page', '/actuator/health', '/v3/api-docs', '/api/v1/public/camp']) {
      expect(covered(path)).withContext(path).toBeFalse();
    }
    expect(rules.some((r) => r.from === '/*')).toBeFalse();
  });
});
