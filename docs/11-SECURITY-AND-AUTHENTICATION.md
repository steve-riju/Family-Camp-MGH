# Security and Authentication Requirements

## Family Camp Booking System

## 1. Security objectives

Protect participant contact and registration data, payment integrity, room inventory, admin operations and system availability. Public participants do not have accounts and do not complete OTP verification. Admin authentication is mandatory. The unauthenticated mobile lookup is a known and accepted product risk only with explicit notice and compensating controls.

## 2. Trust boundaries

- Public browser: untrusted; all fields, totals, callbacks and state claims require backend validation.
- Admin browser: authenticated but still untrusted; enforce authorisation on every API.
- Backend: authoritative policy and state transition layer.
- MySQL: transactional source of truth; restrict network access and credentials.
- Razorpay: external payment provider; verify signatures and reconcile state.
- Email provider: external delivery dependency; no payment-state authority.

## 3. Public access and mobile lookup

No OTP is used. Re-entering the mobile number only detects typing errors and does not prove ownership. The lookup by mobile number alone exposes limited booking information to anyone who knows or guesses the number. This risk must be stated plainly in the privacy notice and approved by the organiser.

Required controls:
- Normalise mobile numbers consistently before lookup.
- Rate-limit by IP and normalised number; use escalating throttles for repeated attempts.
- Return generic no-result messages that do not disclose whether a number has ever registered.
- Monitor repeated sequential/automated lookups and block abusive sources.
- Consider CAPTCHA/challenge if observed abuse justifies it.
- Return only participant name, church, place, payment status and accommodation details.
- Never return email, full mobile, age, gender, payment IDs, gateway references, admin notes or audit data.
- Use HTTPS and avoid caching private lookup responses in shared caches.

If this risk is not acceptable to MGH, the product requirement must change (for example, add OTP or a booking reference plus another factor); do not pretend the current design is secure identity authentication.

## 4. Admin authentication

- Admin routes and APIs require authentication.
- Store passwords using a modern adaptive password hash (e.g. Argon2id or BCrypt with appropriate cost); never plaintext or reversible encryption.
- Use HTTPS-only secure session cookies or a carefully implemented short-lived access/refresh token model. Prefer HttpOnly, Secure, SameSite cookies where compatible with deployment and CSRF protections.
- Rotate/revoke sessions on logout, password change, account disablement and suspected compromise.
- Apply login throttling, generic authentication errors and audit failed attempts.
- Enforce password reset securely; reset tokens must be random, short-lived, single-use and stored hashed.
- Do not place long-lived secrets in browser local storage if avoidable.
- MFA is recommended for admin accounts if feasible; final requirement is pending approval.

## 5. Authorisation

Enforce permission checks in backend services/controllers, not only route guards or hidden UI. Suggested permissions: booking view/edit, participant view/edit, inventory manage, allocation manage, payment view, refund record, pricing configure (pre-launch), report view/export, admin-user manage and audit view. Final role split is pending. Apply least privilege and separate finance/export access if multiple roles are adopted.

## 6. Input validation and application security

- Validate types, lengths, formats, allowed dates, age, enum values and state transitions server-side.
- Use parameterised SQL/JPA and avoid string-built queries.
- Protect against XSS by output encoding and safe rendering; never render user-entered church/name text as HTML.
- Use CSRF protection for cookie-authenticated state-changing requests.
- Configure strict CORS allowlist; do not use wildcard origins with credentials.
- Apply request size limits, security headers, content security policy and sensible timeouts.
- Protect public endpoints against automated abuse and resource exhaustion.
- Keep dependencies patched and scan builds for known vulnerabilities.

## 7. Payment security

- Keep Razorpay key secret and webhook secret server-side.
- Verify checkout signatures and webhook signatures.
- Verify amount, currency, order/booking mapping and provider status.
- Use idempotency for order creation, callback verification and webhook events.
- Never trust frontend payment status or user-submitted payable amount.
- Never log secrets, signatures, full card data or unnecessary provider payloads.
- Do not store card details; Razorpay Checkout handles payment credentials.

## 8. Data protection

Collect only required fields. Encrypt transport with TLS. Restrict database access to backend and operational accounts. Encrypt backups and storage where supported. Mask mobile numbers and payment references in routine logs and list screens. Define retention/deletion periods with the organiser before launch. Do not include personal data in URLs, analytics events or error traces. Avoid sending sensitive participant data to email beyond approved booking details.

## 9. Audit and monitoring

Audit admin changes, login events, permission changes, pricing lock, inventory adjustments, allocations, cancellations, refund records, payment exceptions and exports. Logs should include correlation/request ID, actor, action and timestamp but exclude secrets and unnecessary personal details. Alert on repeated lookup abuse, admin login failures, webhook signature failures, payment mismatches, unexpected inventory negatives and backup failure.

## 10. Operational security

- Separate development, test and production environments.
- Use different payment credentials and email sender configuration per environment.
- Store secrets in environment variables/secret manager; restrict access and rotate when compromised.
- Keep database private; expose only required HTTPS endpoints.
- Apply OS/runtime/database security updates.
- Restrict admin access where practical (IP allowlist/VPN may be considered).
- Test restore procedures, not merely backup creation.
- Have an incident contact and response checklist before camp registration opens.

## 11. Privacy and policy approvals

Before launch approve privacy notice, purpose/legal basis and retention period, mobile lookup risk acceptance, public contact/help details, data export permissions, breach response contact, cookie/analytics usage and refund/cancellation terms. Applicable legal obligations should be reviewed by the organiser; this document is not legal advice.
