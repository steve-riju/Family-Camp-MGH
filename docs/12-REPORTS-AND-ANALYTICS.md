# Reports and Analytics

## Family Camp Booking System

## 1. Objectives

Provide MGH admins with accurate operational and financial visibility for registration, attendance, accommodation, payment, subsidy and refund management. Reports must use backend/database source data and consistent definitions. Report access and export permissions depend on the final admin role model.

## 2. Dashboard metrics

| Metric | Definition |
|---|---|
| Total bookings | Count of booking records, with status filters available |
| Confirmed bookings | Bookings with confirmed full payment under the booking state model |
| Pending payment | Bookings awaiting conclusive payment result |
| Payment review | Bookings requiring admin review, including late verified payment after hold expiry |
| Total participants | Count of participant records, excluding cancelled participants only where the report explicitly says active |
| Adults / Children | Participant counts based on stored age classification snapshot/rule |
| Attendance by date | Count of participant-date selections for each of 15, 16 and 17 January; not booking count |
| Accommodation demand | Participant-night quantities requested by night and Bed/Mat type |
| Paid unallocated | Paid accommodation participant-night quantities not yet assigned to rooms |
| Allocated | Active participant-night room allocations |
| Available stock | Total minus held, paid-unallocated and allocated |
| Gross accommodation | Sum of gross accommodation line snapshots |
| Subsidy | Sum of MGH subsidy line snapshots |
| Participant payable | Sum of participant payable snapshots |
| Verified collections | Sum of successful verified payments, excluding failed/pending attempts |
| Refunds | Sum of recorded refunds, with status distinction |
| Net collections | Verified collections minus completed recorded refunds; show pending refunds separately |

## 3. Required reports

### 3.1 Registration summary
Bookings and participants by booking status, payment status and registration date. Include total bookings, participant count, adults/children and amount totals. Filter by date range/status.

### 3.2 Participant register
Participant name, age/class, gender (restricted), church/place, booking reference, attendance dates and accommodation request. Export permission should be restricted because this is personal data.

### 3.3 Attendance register
Separate lists for 15, 16 and 17 January. One participant can appear in multiple daily lists. Include name, church/place and booking reference; avoid payment data unless required by check-in staff.

### 3.4 Church/place summary
Group bookings and participants by church and place. Normalise whitespace/case for grouping carefully; retain original entered values for display and do not merge distinct churches solely through fuzzy matching.

### 3.5 Age-wise summary
Counts of Child (0–12) and Adult (13+), with clear note that age is self-entered and classification uses the stored entered age.

### 3.6 Accommodation demand
Participant-night quantities by night and type: Bed and Floor Mat. Separate requested, held, paid-unallocated, allocated, cancelled/released and available counts.

### 3.7 Room occupancy
Building/floor/room, night, physical capacity, bed stock, mat stock, active bed allocation, active mat allocation and remaining capacity. Apply the shared-capacity rule and flag discrepancies.

### 3.8 Stay duration
Counts of participants staying one night versus both nights, split by type and optionally age class. Do not infer from attendance days.

### 3.9 Payment reconciliation
Booking reference, payable amount, Razorpay order/payment references (masked), verified amount, currency, provider status, webhook state, reconciliation state and exception reason. Finance-only access recommended.

### 3.10 Subsidy and financial summary
Registration fee totals; accommodation gross charges; MGH subsidy; participant accommodation net; total payable; verified collections; recorded refunds; net collections; outstanding/pending amounts. Clearly label whether figures are booked, paid, refunded or estimated.

V13 (approved 26 Dec 2026) adds:
- Subsidy waived by families.
- Gift offerings.
- Bookings paying the full accommodation amount, and bookings with a gift.
- A *Subsidy waived* column in the by-night section.

The dashboard `Money` card shows full-payment bookings, subsidy waived and gift offerings of **paid** bookings (never unpaid checkouts). Gifts are never refunded, so a cancelled paid booking still counts its gift. The booking Excel export adds Registration, Accommodation net, Subsidy choice, Subsidy waived and Gift offering columns.

V14 (approved 26 Dec 2026) adds the **Gift offerings** report (`gifts`, Money group, CSV/Excel). It has an IST date-range filter (payment date, else created date) and a text search.
- **Statistics, standalone:** successful, pending, failed, not completed and refunded offerings; collected; refunded amount; net collected.
- **Statistics, bookings:** booking gift offerings (paid bookings, V13).
- **Statistics, combined:** all gift offerings (net).
- **Sections:**
  - By source (standalone vs booking).
  - Standalone gift offerings (one row each; name only, no contact details in exports).
  - Standalone offering refunds.
  - Gift offerings with bookings.

Each offering is counted once. Booking gifts come only from bookings and standalone offerings only from `gift_offering`, and pending, failed and expired offerings are never counted as collected. The dashboard shows standalone offerings apart from booking net collections.

### 3.11 Cancellation and refund report
Cancelled bookings/participants, reason, amount affected, refund eligibility decision (if policy exists), manually recorded refund amount/date/status/reference and admin actor.

### 3.12 Audit report
Sensitive admin actions by actor, date, module, action and target. Access restricted to authorised admins.

## 4. Filters and export formats

Common filters: event date/night, booking status, payment status, age class, attendance date, church/place, accommodation type, building/floor/room and created/updated date. Provide CSV and XLSX if implementation capacity permits; CSV is the minimum. Large exports should be asynchronous or paginated to avoid API timeouts.

## 5. Data and calculation rules

- Use immutable booking/participant price snapshots for historical financial reports.
- Use verified payment transactions, not browser callback events, for collections.
- Distinguish refund requested/recorded/pending/completed; only completed refunds reduce net collections.
- Count attendance by participant-date records.
- Count accommodation by participant-night, not booking count.
- A two-night participant contributes two participant-night units.
- Avoid double-counting retries, duplicate webhook events or multiple payment attempts.
- Report currency as INR and use integer paise internally; format as rupees for display.
- Show report generation timestamp and applied filters.

## 6. Privacy and export controls

- Require admin authentication and report-specific permission.
- Mask mobile and provider identifiers unless the report's purpose requires them.
- Do not include email/full mobile in general operational exports by default.
- Record export actor, time, report type and filters in audit log.
- Neutralise spreadsheet formula injection in cells beginning with `=`, `+`, `-` or `@`.
- Do not email sensitive exports automatically.
- Retention and deletion schedule remains pending organiser approval.

## 7. Acceptance checks

Dashboard totals reconcile to detail reports. Attendance totals equal selected participant-date rows. Accommodation demand reconciles to reservation and allocation records. Inventory available never becomes negative. Gross minus subsidy equals net accommodation. Verified collections minus completed refunds equals net collections. Duplicate webhooks and payment retries do not inflate totals. Export totals match on-screen filtered results.
