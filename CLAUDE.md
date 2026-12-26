# Family Camp Booking System (MGH) — project instructions

Camp 15–17 Jan 2027; registration 26 Dec 2026 – 15 Jan 2027 (IST). Mobile-first; public site English + Tamil.

## Source of truth
- Requirements live in `docs/01..16`. Read the relevant doc before implementing; never rewrite docs.
- Unresolved items: `docs/15-OPEN-QUESTIONS.md`. Its "recommended defaults" are **NOT approved** unless listed under *Approved decisions* below. Do not invent business rules; ask.
- Note: docs reference `03-OPEN-QUESTIONS.md`; the actual file is `15-OPEN-QUESTIONS.md`.

## Layout
- `family-camp-backend/` — Spring Boot 4.2.1, Java 21, Maven. Base package `com.family.camp`.
- `family-camp-frontend/` — Angular 18 (standalone), Angular Material 18, SCSS, ngx-translate 16.
- No git commit/push without explicit user approval.

## Stack notes (Boot 4 differs from most tutorials)
- Spring Framework 7, Spring Security 7, Hibernate 7, **Jackson 3** (`tools.jackson.*`; annotations still `com.fasterxml.jackson.annotation`).
- Test slices moved: `org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest`. Use `@MockitoBean`, not `@MockBean`.
- Do not upgrade major versions (Java, Boot, Angular) without user approval.

## Backend conventions
- Feature packages under `com.family.camp` (config, security, common, booking, participant, inventory, payment, ...). No empty packages.
- Controllers thin; rules in services; DTOs only (never expose entities).
- Responses: `common.response.ApiResponse` envelope `{success, data | error{code,message,fieldErrors}, meta{requestId}}`.
- Errors: throw `common.exception.BusinessException(ErrorCode)`; `GlobalExceptionHandler` maps everything. Never leak stack traces/SQL/provider payloads.
- Schema owned by **Flyway** (`src/main/resources/db/migration`, V1–V14 + `R__reporting_views`; V1–V11 from approved `docs/17` v0.3, V12 = `duplicate_dismissal`, V13 = `subsidy_waiver_and_gift`, V14 = `standalone_gift_offering`); Hibernate `ddl-auto=validate`. Never edit an applied migration; add a new one and explain its impact first. No triggers.
- Concurrency (docs/17 §7): lock order booking → payment_order → payment_transaction → accommodation_hold → room → inventory_pool (ids asc); admin setup prefixes building → floor → room. Lock the parent before inserting children; conditional status updates; no locks across transactions or provider calls. Read ids with scalar queries before a locked read (a locked query does not refresh an already-loaded entity); pools are locked via `em.refresh(p, PESSIMISTIC_WRITE)`.
- Money = integer paise (`long`). Timestamps stored UTC; business rules use `app.business-zone` (Asia/Kolkata). Camp dates are `DATE`.
- Secrets only via env vars (`DB_URL`, `DB_USERNAME`, `DB_PASSWORD`, later Razorpay/email). Never commit them; never log PII/secrets.
- Security: deny by default. `/api/v1/public/**` and `/api/v1/webhooks/**` open (CSRF-exempt, cookie-less). `/api/v1/admin/**` = ROLE_ADMIN via server-side session (A10) + SPA CSRF (`XSRF-TOKEN` cookie → `X-XSRF-TOKEN` header); only `/admin/auth/csrf` and `/admin/auth/login` are anonymous.
- Admin changes: client sends the `version` it read (stale → `CONCURRENT_MODIFICATION`); sensitive changes write `audit.AuditService.recordAdmin` with before/after; reasons mandatory where docs require.
- Admin API times are IST `OffsetDateTime` (the portal `ist` pipe expects an offset string); never send raw `Instant`s for display.
- Env (production): `APP_HASH_KEY` (HMAC for IP/subject hashes), `BOOTSTRAP_ADMIN_USERNAME`/`BOOTSTRAP_ADMIN_PASSWORD` (min 8 chars; creates the first admin only if none exists; the password is also the shared initial password of admins added in the portal, so keep it set), `SECURE_COOKIES` (default true), `API_PROXY_SECRET` (same value in Cloudflare Pages; see Hosting).
- Profiles: `dev` (CORS localhost:4200, Swagger on). No profile = safe defaults.

## Frontend conventions
- API base `/api/v1` (dev proxy → localhost:8080 via `proxy.conf.json`). All HTTP errors become `core/api/ApiError` (translate by `code`).
- i18n via ngx-translate, files in `public/i18n/{en,ta}.json`; `LanguageService` persists choice per session. Admin portal English-only (plain English in templates, no translation keys).
- Admin area: `src/app/admin/` lazy at `/admin` (`admin.routes.ts`); `core/` has `AdminApiService`, `AdminAuthService` (fetches `/admin/auth/csrf` before login), UX-only `adminAuthGuard`, `adminSessionInterceptor` (activity/401/offline → `AdminSessionEvents`, consumed by lazy `SessionTimeoutService`; keep dialog code out of the initial bundle; registered before `apiErrorInterceptor`), `format.ts` (paise/IST helpers, `applyServerErrors`). Send the `version` you loaded with every update. Shared admin styles live in `styles.scss` (component style budget 2 kB). IST times use string helpers, never the browser zone.
- Hosting: Cloudflare Pages (root `family-camp-frontend`, build `npm run build`, output `dist/family-camp-frontend/browser`). `npm run build` also writes `404.html` (copy of index.html) and fails if the CSP misses an inline handler (`scripts/spa-404.mjs`); `public/_redirects` rewrites real app routes to `/` (HTTP 200; add every new public route there, checked by `spa-routes.spec.ts`), all other paths get 404; `public/_headers` = CSP/frame/permissions headers (no HSTS, by decision) (allow any new third-party origin there). `functions/api/[[path]].js` forwards `/api/*` to `https://api.familycamp.in` (Cloudflare Tunnel → backend), so the app keeps relative `/api/v1` URLs. `common.web.ClientIpFilter` trusts `X-Visitor-IP` (with `X-Proxy-Secret`) or `CF-Connecting-IP` only from loopback (cloudflared); use `audit.ClientIp.current()`, never `getRemoteAddr()`.
- Render backend-calculated totals/availability; never compute authoritative prices client-side.

## Commands
- Backend tests: `cd family-camp-backend && mvn test`. In MockMvc tests use `support.AdminTestSupport.as(admin)` + `xsrf()`; never Spring's `csrf()` post-processor (it swaps the CsrfFilter repository in the shared context). DB tests use profile `test` → `family_camp_test` only (never `family_camp`); credentials from env vars or git-ignored `family-camp-backend/.env` (`DB_USERNAME`, `DB_PASSWORD`). `dev`/`test` profiles import `.env`; production never does.
- Checkout/payment flows commit several short transactions, so their tests are not `@Transactional`: use `support.BookingDbSupport` (snapshot seeded state, `restore()` in `@AfterEach`), mock `payment.RazorpayGateway` with `@MockitoBean`, and call jobs directly (`app.scheduling.enabled=false` in the test profile).
- Local MySQL 8.0.39 runs with `log_bin=1` (no triggers without SUPER) and `lower_case_table_names=1` (keep all table names lowercase).
- Frontend: `npm run build`, `npx ng test --watch=false --browsers=ChromeHeadless`.

## Approved decisions
1. Stack: Java 21 / Spring Boot 4.2.1 / MySQL 8 / **Angular 18 (stay; do not upgrade)** + Material. Package `com.family.camp`.
2. Inventory holds are gender-based (night × type × pool). Per room: bed stock + mat stock ≤ physical capacity; one person = one slot (bed or mat).
3. Additional mobile = booking-level alternative contact number only (no name/relationship).
4. One accommodation type per participant across all selected nights (V1).
5. Admin portal English-only; public site English + Tamil. **All emails English only.**
6. Release plan: R1 = public launch scope; R2 = rooms/allocation, refunds, reports (before ~10 Jan).
7. Registration window (D1/D2): defaults open 26 Dec 2026 00:00 IST, close 15 Jan 2027 23:59 IST (A7 approved: closing minute is included, accepted to 23:59:59.999; stored `closes_at` = exclusive next minute; API `registrationClosesAt` = closing minute). NOT hardcoded: admin can change close time, extend/reduce, pause, reopen, close permanently. All audited. IST everywhere.
8. Room stock (D4): configured once per room, applies independently to each night (15 & 16 Jan); availability tracked per night.
9. Booking contact who attends must be a participant (D5). Duplicates (D6): warn admin, never block or merge. Possible duplicate = same normalised name (case/spaces/punctuation ignored) + age ±1 in different CONFIRMED/PAYMENT_REVIEW bookings; shown as notification on confirm/edit, on booking detail and in the duplicates report; admin may mark a pair "not a duplicate" (reason, audited).
10. Emails (D7): R1 booking confirmation + payment receipt; R2 room-allocation email on each change (an unsent one already covers later changes; content rendered at send time). Outbox worker sends via SMTP (env `MAIL_HOST`, `MAIL_PORT`, `MAIL_USERNAME`, `MAIL_PASSWORD`, optional `MAIL_FROM`); idle until a password is set; never sent from tests; mail health check disabled.
11. Accommodation fully optional (D8): never block registration because accommodation is sold out; any combination of attendance days; no participant cap.
12. Admin edits (D9): allowed on paid bookings; warn with previous/revised/difference; reason mandatory; audited; never auto-charge/refund; record difference for manual settlement.
13. Late payment (D10): verify → if same night/type/pool still available, re-reserve and confirm automatically; else PAYMENT_REVIEW + in-portal admin notification; never overbook; never discard payment.
14. Allocation (D11): manual, per participant per night; different rooms per night allowed; "same room both nights" convenience option; multiple families may share a room.
15. Inventory changes after launch (D12): allowed, audited, never below held+paid+allocated.
16. One ADMIN role in V1 (D14).
17. Accommodation model: Men's and women's dorms = mats only (separate MALE/FEMALE mat inventory per night). Beds only in mixed-family rooms; family/bed placement decided manually by admin.
18. Gender Male/Female only (A1). Beds open to anyone, one BED/FAMILY pool (A2). Family rooms beds only (A4). Allocate only to a room matching the reserved pool (A5).
19. Dormitory (A3): adults use own-gender dorm; a child on a mat may choose either dorm independently (even with no adult on a mat).
20. Holds vs registration (A8): 5-min checkout hold is NOT a registration; unpaid bookings never in lookup/counts/reports; retry needs fresh availability + new hold, and only while registration is open (B1). Admins may view unpaid bookings, hidden by default (B2).
21. Late payment after close (A9): confirm if available + notify admin; re-reservation all-or-nothing across nights (A9b). PAYMENT_REVIEW reported separately (B3). Payment on a cancelled booking → manual admin review (B4).
22. Admin login (A10): server-side session cookie (HttpOnly, Secure, SameSite=Strict) + CSRF; BCrypt; 5 failed attempts → 15-min lock, failures recorded as security events; first admin bootstrapped from env vars only if none exists; no admin-user management yet.
23. Pricing publish-lock is permanent: no unlock; every price mutation after lock → `PRICING_LOCKED`. Inventory stays editable after lock.
24. A6 (revised 22 Dec 2026): `CLOSED_PERMANENTLY` can be reopened by an admin (reason, audited); while closed, pause and window changes are refused until reopened.
25. Event and terms settings stay editable after launch (the pricing lock applies to prices only).
26. Admin sessions (revised 23 Dec 2026): 15 min idle → 2-min warning → session ends, enforced by `security.AdminSessionFilter` (idle calls get `ADMIN_SESSION_IDLE`; only extend/logout allowed). Disabling an admin or changing a password ends that admin's other sessions on their next request (`ADMIN_SESSION_REVOKED`). Admins added in the portal start with `BOOTSTRAP_ADMIN_PASSWORD`; changing it is optional (banner, not forced). Password min 8, not the current or shared initial one. "Remove" = disable (never delete); not yourself, never the last active admin.
27. Payments: Razorpay **test mode** first (env `RAZORPAY_KEY_ID`, `RAZORPAY_KEY_SECRET`, `RAZORPAY_WEBHOOK_SECRET`); live keys later.
28. Mobile numbers (primary, alternative, lookup): Indian mobiles only — 10 digits starting 6–9; accept +91/0/spaces, store `+91XXXXXXXXXX`.
29. A11 lookup shows CONFIRMED, PAYMENT_REVIEW ("payment received – under review"), CANCELLED; never unpaid. A13 bounds: age 0–120, name ≤100, church ≤150, place ≤100. A15 hold = 5 min via env. Booking reference format `FC27-XXXXXX`.
30. Tamil text: drafted by us in `public/i18n/ta.json`, must be reviewed by a native speaker before launch.
31. Default admin is created only by the env bootstrap (never by a migration). Dev profile URL uses `createDatabaseIfNotExist=true`.
32. Child = age 12 and under, fixed (not admin-editable); keep the DB constraint. A14: six-column pricing (bed/mat × gross/subsidy/net).
33. A12: `manual_collection` records money collected outside checkout (booking, amount, date, method/reference, admin); audited; counted in financials; never alters Razorpay rows.
34. Payment review (D10/B4): resolutions are server-checked; refunds are only recorded (never initiated); accommodation is provided only if every needed night is free (never overbook). ALTERNATIVE_ACCEPTED / BOOKING_REINSTATED wait for R2 edits/cancellations.
35. Database backup (24 Dec 2026): admin re-enters own password (wrong = counts towards lockout); `backup.DatabaseDumper` writes a pure-Java SQL dump from one consistent InnoDB snapshot (no mysqldump, no locks) on one background thread; one at a time; ZIP downloadable only by its creator, deleted after download / 30 min / restart; create + download audited. Not encrypted (approved).
36. Voluntary full payment + gift (26 Dec 2026, V13):
    - Subsidy opt-out is one choice per booking (default subsidised; ignored without accommodation). The waived amount is stored per charge/line.
    - Gift is booking-level, optional, never refunded (kept on full cancellation; excluded from refund caps). Validated server-side; `app.booking.gift-max-paise` (₹1 crore) is a typo guard, not a business limit.
    - payable = reg + gross − subsidy + gift.
    - Admins may edit both via D9.
    - Public lookup never shows the gift.
37. Standalone gift offering (26 Dec 2026, V14, package `gift`): landing-page gift with no booking.
    - Always available, independent of the registration window. Only the amount is required (≥ ₹1). Name, mobile and email are optional; anonymous is allowed.
    - `app.gift-offering.max-paise` (₹1 crore) is a technical guard, not a business limit. Receipt `GIFT27-XXXXXX`.
    - Separate Razorpay orders, records, idempotency and webhook routing. Success only after backend verification. Pending/failed/expired never count as collected.
    - English receipt email only when an email was given.
    - Refunds are recorded only: full or partial, reason mandatory, audited. Reported apart from booking gifts; not part of booking `netCollections`.

## Pending
Non-blocking default A16 in `docs/17` §12. Also: refund/privacy text; hosting/domain; **replace placeholder email `abc@gmail.com`** in `public/core/camp-info.ts` (venue + public contacts live there) and in admin Event settings (help email used by emails); Razorpay live; `MAIL_PASSWORD` (Gmail App Password).
