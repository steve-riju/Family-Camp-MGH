// Post-build step, run by `npm run build`.
//
// 1. CSP guard (QA D-02): public/_headers allows inline script only by hash. Fail the build if the built
//    index.html contains an inline script or event handler whose hash is not in that policy, instead of shipping a
//    site whose styles or scripts the browser would silently block.
// 2. 404 page (QA D-13): copies index.html to 404.html. Cloudflare Pages treats a project WITH a top-level 404.html
//    as a normal site: paths that are not files and not rewritten in public/_redirects are answered with 404.html
//    and HTTP 404. Because 404.html is the app shell, Angular still boots there and shows its translated
//    "page not found" view. Real app routes are rewritten to "/" (index.html) with HTTP 200 by public/_redirects.
import { createHash } from 'node:crypto';
import { copyFileSync, existsSync, readFileSync } from 'node:fs';

const dir = 'dist/family-camp-frontend/browser';
if (!existsSync(`${dir}/index.html`) || !existsSync(`${dir}/_headers`)) {
  console.error(`post-build: ${dir}/index.html or _headers not found; run ng build first.`);
  process.exit(1);
}

const html = readFileSync(`${dir}/index.html`, 'utf8');
const csp = readFileSync(`${dir}/_headers`, 'utf8');
const inline = [
  ...[...html.matchAll(/\son[a-z]+="([^"]*)"/g)].map((m) => m[1]),
  ...[...html.matchAll(/<script(?![^>]*\ssrc=)[^>]*>([\s\S]*?)<\/script>/g)].map((m) => m[1]),
];
const missing = inline.filter((code) => !csp.includes(`'sha256-${createHash('sha256').update(code).digest('base64')}'`));
if (missing.length) {
  console.error('post-build: inline script not allowed by the CSP in public/_headers:', missing);
  process.exit(1);
}

copyFileSync(`${dir}/index.html`, `${dir}/404.html`);
console.log(`post-build: CSP covers ${inline.length} inline handler(s); wrote 404.html`);
