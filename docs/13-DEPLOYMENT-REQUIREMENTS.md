# Deployment Requirements

## Family Camp Booking System

## 1. Status and assumptions

This is a deployment baseline, not a final hosting decision. Proposed stack is Angular frontend, Java 21/Spring Boot backend and MySQL 8. The architecture/hosting choice remains subject to stakeholder approval. Production must be stable before registration opens on 26 December 2026 and remain monitored through the event and post-event reconciliation.

## 2. Environments

Maintain separate:
- Local development.
- Shared development/integration (if needed).
- Staging/UAT with Razorpay test credentials and test email configuration.
- Production with live Razorpay credentials and approved sender domain.

Never reuse production payment secrets or participant data in development. Use synthetic/test data in staging unless a controlled migration is explicitly approved.

## 3. Production topology

Recommended logical topology:
- Static Angular application hosted behind HTTPS CDN/static hosting.
- Spring Boot API behind HTTPS reverse proxy/load balancer.
- Private MySQL 8 database reachable only by backend/authorised operations.
- Razorpay webhook endpoint exposed through HTTPS.
- Email provider accessed outbound from backend/worker.
- Background scheduler/outbox worker for hold expiry, email retries and payment reconciliation.
- Centralised logs/metrics/alerts and encrypted backups.

A modular monolith is sufficient; Kubernetes/microservices are not required by the current scale/scope. Final provider, region, domain, budget and data-residency choices must be approved.

## 4. Domain, TLS and network

- Configure production domain and API subdomain.
- Enforce HTTPS and redirect HTTP to HTTPS.
- Use valid auto-renewing TLS certificates.
- Configure strict CORS for the exact frontend origin(s).
- Expose only required ports; database must not be public.
- Restrict admin access further where practical (VPN/IP allowlist optional).
- Configure DNS TTL and deployment rollback plan before launch.

## 5. Runtime and configuration

Externalise configuration for database URL/user/password, frontend origin, JWT/session secrets, Razorpay key ID/secret/webhook secret, email provider credentials, public base URL, timezone, registration open/close timestamps, logging level and file/storage locations. Secrets must not be committed to Git or bundled into frontend assets. Use different credentials per environment.

Set timezone explicitly to Asia/Kolkata for business rules and persist timestamps consistently (prefer UTC storage with offset-aware conversion at boundaries). Camp dates remain local calendar dates. Do not rely on server machine timezone defaults.

## 6. Database and migrations

- Use MySQL 8 with InnoDB and utf8mb4.
- Use Flyway or equivalent versioned migrations.
- Back up before production migrations.
- Test migrations against a production-like database copy.
- Apply schema migrations as a controlled deployment step; do not run destructive schema changes automatically without review.
- Restrict database credentials by least privilege.
- Enable slow query monitoring and connection pool limits.
- Ensure transactional isolation/locking supports inventory reservation concurrency.

## 7. Build and release pipeline

Recommended pipeline:
1. Pull request and code review.
2. Frontend lint/build/unit tests.
3. Backend compile/unit/integration tests.
4. Dependency/security scanning.
5. Build immutable frontend/backend artifacts.
6. Deploy to staging.
7. Run smoke, API contract, payment sandbox and inventory concurrency tests.
8. Obtain release approval.
9. Back up database and deploy production.
10. Run health checks and critical workflow smoke tests.
11. Monitor and retain rollback artifacts.

Use tagged releases and document the deployed commit/version. Avoid direct unreviewed edits on production servers.

## 8. Operational jobs

- Expire five-minute accommodation holds safely and idempotently.
- Retry email outbox messages with backoff and dead-letter/error visibility.
- Reconcile pending Razorpay orders/transactions.
- Alert on stuck jobs, missed executions and repeated failures.
- Do not expire bookings without accommodation based on the accommodation hold timer.

## 9. Monitoring and alerting

Monitor API availability/latency/error rate, database connectivity/space, CPU/memory/disk, payment order/verification failures, webhook signature/processing failures, stale payment states, late payment review queue, inventory negative/discrepancy checks, email failure queue, scheduled job health and backup completion. Alert an identified operator; the contact/rota is pending.

## 10. Backup and recovery

- Automated encrypted database backups at a frequency approved for the event's transaction volume.
- Retain backups according to organiser-approved retention schedule.
- Keep at least one backup copy isolated from the production host/account.
- Test point-in-time recovery if supported and perform a restore drill before go-live.
- Define recovery point objective (RPO) and recovery time objective (RTO) with MGH; values are not yet supplied.
- Back up deployment configuration and migration history, excluding plaintext secrets from ordinary backup bundles.

## 11. Go-live checklist

- [ ] Domain, TLS, DNS and CORS verified.
- [ ] Production database private and backups tested.
- [ ] All migrations applied and verified.
- [ ] Admin accounts created securely; default credentials removed.
- [ ] Razorpay live account/KYC/settlement configuration approved and test transaction completed as appropriate.
- [ ] Webhook URL, secret and subscribed event types verified against current Razorpay documentation.
- [ ] Email sender/domain verified; bounce/retry behaviour tested.
- [ ] Pricing reviewed and locked at public go-live.
- [ ] Registration open/close timestamps approved in IST.
- [ ] Room inventory and gender policy loaded and reconciled.
- [ ] Privacy, terms, cancellation/refund and contact pages approved.
- [ ] Monitoring, alerts, operator contacts and incident procedure active.
- [ ] Load/concurrency tests and mobile browser tests passed.
- [ ] Rollback and restore procedures rehearsed.

## 12. Event-period operations

Have a named technical operator and organiser contact available during registration close, camp arrival and payment reconciliation. Monitor payment-review queue and accommodation allocation daily. Freeze nonessential deployments during peak registration and camp dates. Record any emergency manual change with reason and audit trail.

## 13. Post-event shutdown/retention

Do not immediately delete the application/database after camp. Reconcile payments/refunds, export approved reports, complete finance review, archive required records and then apply the retention/deletion policy. Retention duration and who approves deletion remain open.
