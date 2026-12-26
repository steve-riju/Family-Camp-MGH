# Admin Portal Requirements

## Family Camp Booking System

## 1. Purpose and access

The admin portal is for authorised MGH organisers to manage registrations, participants, rooms, inventory, payments, manual refunds and reporting. All admin APIs require authentication and permission checks. The final role model is pending; a single Admin role is a reasonable V1 default only if approved. Do not assume that every admin should see/export financial or personal data.

## 2. Navigation structure

Recommended modules:

1. Dashboard
2. Bookings
3. Participants
4. Buildings / Floors / Rooms
5. Inventory
6. Accommodation Allocation
7. Payments
8. Cancellations / Refund Records
9. Reports / Exports
10. Pricing and Launch Settings (pre-launch only)
11. Admin Users / Roles (if multi-role approved)
12. Audit Logs

## 3. Dashboard

Display:
- Total bookings and participants.
- Confirmed, pending-payment, cancelled, expired and payment-review bookings.
- Adult/child totals.
- Attendance totals for each camp date (count participant-date records, not unique booking count).
- Accommodation demand by night and type.
- Active holds, paid-but-unallocated demand, allocated quantity and available quantity.
- Payment collections, gross accommodation charges, subsidies, manual refunds and net collected amounts.
- Exception queues: late payment, amount mismatch, webhook failure, stale pending payment, inventory discrepancy and email failure.

Metric definitions must match `12-REPORTS-AND-ANALYTICS.md`.

## 4. Booking management

### List and search
Filters should include booking reference, booking/payment status, date created, church/place, participant name and contact mobile. Mask mobile values in list views. Search must be permission-controlled and rate-limited where applicable.

### Booking detail
Show:
- Public booking reference and timestamps.
- Contact mobile (masked by default; reveal only to authorised roles when necessary) and optional email.
- Participant list and each participant's age class, attendance dates and accommodation request.
- Itemised registration/accommodation gross/subsidy/net snapshot.
- Payment order/transaction status and provider reference with safe masking.
- Night-wise room allocation.
- Admin notes and audit history according to role.

### Changes
Admins may correct data, but changes require a reason and audit event. Before save, show impact on totals and inventory. Paid booking changes that increase/decrease amount must be blocked unless the organiser has approved a defined additional collection/refund/credit workflow. Do not silently rewrite original price snapshots.

## 5. Participant management

- Search by participant, church/place, age class, attendance date and accommodation state.
- Open participant record in booking context.
- Correct name, age, gender, church/place, attendance and accommodation only with validation and audit.
- Warn on possible duplicates; do not automatically merge participants.
- Keep participant identity/history stable when editing.
- Gender choices and exception handling must follow the approved organiser policy.

## 6. Building, floor and room management

Hierarchy: Building → Floor → Room. Each room requires a unique admin-visible name/code within its parent, active/inactive status, gender policy and physical capacity. Maintain per-night Bed and Floor Mat stock. Type stock totals must not exceed physical room capacity under the current one-person/one-slot assumption. Capacity unit and stock requirements require confirmation.

Do not hard-delete rooms/buildings referenced by allocations or historical records. Deactivate them instead. Changes affecting committed allocations require explicit conflict detection and an audited override process.

## 7. Inventory and allocation

Provide separate views for each night and accommodation type. Show total, held, paid-unallocated, allocated and available values. The backend formula is:

`available = total - held - paid_unallocated - allocated`

Show participant-level paid requests awaiting room assignment. Admin manually assigns each participant for each night. Validate gender policy, room type stock and shared physical capacity inside a database transaction. Reassignment must release the prior allocation and create the new allocation atomically. Preserve allocation history and assigning admin identity.

## 8. Payment and refund operations

Payment screen must distinguish booking status from payment status. Show Razorpay order, attempts, verified payment, webhook history and reconciliation result. Never store API secrets in UI or expose complete webhook payloads. Late payment after expired hold must enter review. Manual refund recording captures amount, currency, date, reason, method/reference, external processing reference and admin. The app records, but does not initiate, refunds under the current scope.

### Standalone gift offerings (V14, approved 26 Dec 2026)

Menu item *Standalone gift offerings* (`/admin/gift-offerings`).
- **List columns:** receipt number, contributor name (or *Anonymous*), email, mobile, amount, status, Razorpay payment reference and payment date.
- **Search** by receipt, name, email, payment reference or mobile (3+ digits). **Filters:** status and IST date range (payment date, else created date). Sorting by date, receipt, name, amount or status; pagination.
- A summary shows successful offerings, collected, refunded and net for the current filter.
- **Detail:** contributor, amount, status, Razorpay order and payment ids, method, how it was verified (checkout, webhook or reconciliation), payment attempts (including duplicate or mismatched captures), email receipt status and the refund history.
- **Record refund** (paid offerings only): amount ≤ remaining, method, reference, mandatory reason. Sends the `version` read; audited as `GIFT_OFFERING_REFUND_RECORDED`.
- The dashboard shows standalone offerings (successful count, net of refunds) separately from booking money. The *Gift offerings* report covers both kinds apart (docs/12 §3.10).

## 9. Pricing and launch lock

Before launch, authorised admins can configure Adult/Child registration fees, Bed/Mat gross rates and subsidies. Show a complete preview and require explicit confirmation. When public registration is activated, lock the pricing version. Backend must reject edits after lock. Retain immutable historical snapshots. Provide no ordinary “unlock” action after launch; any exceptional correction needs a separately approved governance process.

## 10. Reports and exports

Refer to `12-REPORTS-AND-ANALYTICS.md`. Export permission should be separate from view permission where possible. Record who exported which report and when. CSV exports must neutralise spreadsheet formula injection and include only fields needed for the report.

## 11. Audit and settings

Audit booking edits, participant changes, allocation/reallocation, inventory capacity changes, cancellations, refunds, price setup/lock, role changes, exports, payment exception resolution and system settings. Include actor, timestamp, action, target, reason and safe before/after values. Do not put passwords, secrets or unnecessary sensitive values in audit logs.

## 12. Operational usability

- Desktop/tablet optimised, responsive on mobile for urgent operations.
- Tables require search, filters, sorting and pagination.
- Destructive or financially consequential actions require confirmation and reason.
- Show inline success/error messages; avoid browser-native alert/confirm dialogs.
- Use explicit status labels and distinguish pending, verified, failed and review states.
- Support English and Tamil if admins need both; translation coverage must match public UI.

## 13. Pending approvals

Admin role matrix; exact gender policies and mixed-family exceptions; capacity and stock model; capacity edits after launch; post-payment change workflow; cancellation/refund policy; receipt/invoice rules; report/export permissions and retention.
