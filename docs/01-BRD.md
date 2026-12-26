# Business Requirements Document (BRD)

## Family Camp Booking System

| Document field | Value |
|---|---|
| Event | Family Camp |
| Event dates | 15–17 January 2027 |
| Organising body | Madurai Gospel Hall (MGH) |
| Registration window | 26 December 2026 00:00 IST – 15 January 2027 23:59 IST (default; admin-configurable) |
| Document status | Updated stakeholder-review draft |
| Version | 1.1 |
| Updated | 18 December 2026 |

---

## 1. Executive summary

The Family Camp Booking System is a mobile-first, bilingual (English and Tamil) web application for registering individuals and families for the Family Camp scheduled from 15 to 17 January 2027. A booking contact can register multiple participants under one booking. Participants do not create accounts and do not complete OTP verification. The contact mobile number is entered twice during registration to catch typing errors and is used later to look up bookings.

The system includes:

- A public booking website.
- An authenticated admin portal.
- Participant-wise attendance and accommodation selection.
- Room-wise accommodation inventory with gender-based room rules and manual room allocation by admins.
- Configurable registration fees, accommodation rates and MGH subsidies, set before public go-live and locked from the moment the public website goes live.
- Full online payment through Razorpay.
- Optional email delivery of booking details and payment receipt; no WhatsApp integration.
- Public booking lookup using the registered mobile number without OTP.

## 2. Business objectives

1. Provide a straightforward mobile-first registration experience.
2. Allow one booking contact to register multiple candidates.
3. Capture actual attendance dates independently from accommodation nights.
4. Calculate registration fees, accommodation charges, MGH subsidies and participant payable consistently.
5. Prevent overbooking during concurrent registration/payment attempts.
6. Allow admins to manage rooms, gender allocation, inventory, bookings, payments and manual refunds.
7. Provide reliable Razorpay payment verification and reconciliation.
8. Provide English and Tamil user experiences.

## 3. Scope

### 3.1 In scope

- Responsive, mobile-first public website in English and Tamil.
- Registration period from 26 December 2026 through 15 January 2027.
- Registration contact mobile number entered twice; no OTP and no participant account.
- Multiple participants under one booking.
- Required participant details: name, age, gender, church name and place.
- Optional email, additional mobile number and accommodation preference.
- Reuse of church name and place across participants through a checkbox, with individual editing before submission.
- Actual attendance-date selection from 15, 16 and 17 January 2027.
- Optional accommodation per participant; Bed or Floor Mat; one or both overnight periods.
- Overnight periods: 15 January night and 16 January night.
- Room/building/floor inventory with gender-based room allocation rules.
- Manual room assignment by admin after registration/payment; allocation updates are visible in the portal.
- Shared physical room capacity: bed occupants and floor-mat occupants both consume the same room capacity.
- Five-minute temporary inventory hold during checkout.
- Server-side pricing calculation and booking-level price snapshots.
- Full-payment-only Razorpay integration.
- Server-side payment verification, webhook processing and reconciliation.
- Public booking lookup using registered mobile number without OTP.
- Lookup fields: participant name, church, place, payment status and accommodation details.
- Optional email notifications for booking details and payment receipt.
- Admin login, booking management, participant management, manual room allocation, payment review, manual cancellation/refund recording and reports.
- Pre-launch price configuration and price lock after launch.
- Audit logs for sensitive admin actions.
- CSV/Excel reports for authorised admin users.

### 3.2 Out of scope

- Participant accounts/passwords.
- OTP/SMS verification gateway.
- WhatsApp notifications or confirmation sharing.
- Partial payments, deposits or instalments.
- Participant self-service booking modifications after submission/payment.
- Participant self-service cancellation or refund request form.
- Automatic refund initiation or automatic refund settlement. Admin processes refunds manually and records the outcome.
- Participant selection of a specific room.
- Automatic room assignment; room assignment is performed manually by admin.
- Price changes by admin after the website is live.

## 4. Stakeholders and roles

| Role | Responsibilities |
|---|---|
| Booking contact | Enters contact details, registers one or more participants, reviews the booking and pays the full amount. |
| Participant | Person attending the camp; represented as a participant record under a booking. |
| Admin | Manages bookings, participant corrections, rooms, room allocation, inventory, cancellations, refund records and reports. |
| Finance/admin team | Reviews Razorpay transactions and manually processes/records refunds. |
| Camp organising team | Confirms camp policies, room capacities, gender rules, prices and subsidies. |
| Technical operator | Maintains deployment, database, integrations, security and backups. |

## 5. Confirmed business rules

### 5.1 Event and registration dates

- Camp dates: 15, 16 and 17 January 2027.
- Registration opens: 26 December 2026.
- Registration closes: 15 January 2027 at 23:59 IST by default (confirmed 22 Dec 2026). Submissions are accepted until 23:59:59 IST. The admin can change the closing date and time; it is configuration, not hardcoded. Use India Standard Time (IST) consistently.
- Admin must also have a manual registration open/closed control. Closing registration prevents new public bookings but must not prevent admin from viewing existing records.

### 5.2 Attendance dates

- The participant selects actual attendance dates, not merely a count of days.
- Available dates are 15 January, 16 January and 17 January 2027.
- Attendance dates are selected independently for each participant.
- Attendance duration does not change the compulsory registration fee.
- The system must not infer accommodation nights from attendance dates or vice versa.
- The organiser must confirm whether attendance dates control meal/session counts or are informational only; the selection itself is confirmed.

### 5.3 Age classification

The participant enters their age as a number. The system uses the entered age directly for pricing classification; it does not calculate age from date of birth or registration date.

- Child: age 0 through 12 inclusive.
- Adult: age 13 and above.
- Negative age is invalid. The UI should explain that age must be entered as a whole number of years.
- Age category should be stored as a pricing snapshot on the booking so later administrative corrections do not silently rewrite the original charge.

### 5.4 Registration fee

| Category | Initial fee per participant |
|---|---:|
| Adult (13+) | ₹200 |
| Child (0–12) | ₹100 |

- Registration fee is compulsory for every participant, whether or not accommodation is required.
- The fee is the same regardless of attendance dates or number of days.
- Rates are configured before launch and cannot be edited through the admin portal after the website goes live.

### 5.5 Accommodation and overnight periods

- Accommodation is optional per participant.
- Accommodation types: Bed and Floor Mat.
- Accommodation is charged per night.
- Night 1: 15 January 2027 night (overnight stay from 15 to 16 January).
- Night 2: 16 January 2027 night (overnight stay from 16 to 17 January).
- A participant requiring one night selects either Night 1 or Night 2.
- A participant requiring both nights selects both.
- A participant not requiring accommodation pays only the registration fee.
- Room selection is not available to public users.
- Admin manually assigns participants to rooms and updates the portal.

### 5.6 Initial accommodation rates and MGH subsidy

| Item | Bed | Floor Mat |
|---|---:|---:|
| Gross price per night | ₹300 | ₹100 |
| MGH subsidy per night | ₹150 | ₹100 |
| Participant payable per night | ₹150 | ₹0 |

These are the initial values supplied by the organising team. They must be editable in pre-launch configuration only. The calculation formula is fixed in the application; amounts are not hardcoded.

### 5.7 Pricing formula

For each participant:

`Registration fee = configured fee for the entered-age category`

`Gross accommodation = configured gross rate per night × selected night count`

`MGH subsidy = configured subsidy per night × selected night count`

`Participant accommodation payable = max(0, gross accommodation − MGH subsidy)`

`Participant total payable = registration fee + participant accommodation payable`

For the booking:

`Booking total payable = sum of participant total payable amounts`

The system must display and store gross amount, MGH subsidy and participant payable separately. The backend is authoritative; frontend totals are indicative only until recalculated by the backend.

Two-night examples using the initial rates:

| Participant | Accommodation | Registration | Gross accommodation | MGH subsidy | Total payable |
|---|---|---:|---:|---:|---:|
| Adult | Bed | ₹200 | ₹600 | ₹300 | ₹500 |
| Adult | Floor Mat | ₹200 | ₹200 | ₹200 | ₹200 |
| Child | Bed | ₹100 | ₹600 | ₹300 | ₹400 |
| Child | Floor Mat | ₹100 | ₹200 | ₹200 | ₹100 |

One-night amounts are calculated using one night only. A no-accommodation participant pays ₹200 (adult) or ₹100 (child).

### 5.7a Voluntary full payment and gift offering (approved 26 Dec 2026)

Families with accommodation may pay the full accommodation amount without the MGH subsidy (default: subsidised; one choice per booking), and any booking may add an optional gift offering towards camp expenses (default ₹0, never refunded). Booking total = registration + accommodation gross − applied subsidy + gift. Both are stored on the booking and every price snapshot, shown to admins, reported (full-payment bookings, subsidy waived, gift offerings) and acknowledged in the confirmation and receipt emails. Details: docs/04 §5 "Voluntary full payment and gift offering".

### 5.7b Standalone gift offering (approved 26 Dec 2026)

Anyone may give a gift offering towards camp expenses from the landing page ("Support Family Camp 2027" → "Make a Gift Offering") without a booking. It is always available, independent of the registration window.
- Only the amount is required; name, mobile and email are optional (anonymous offerings are allowed).
- Payment goes through Razorpay as its own order, completely separate from bookings (no booking is created or linked).
- A receipt (`GIFT27-XXXXXX`) is shown only after the backend has verified the payment, and emailed in English if an email was given.
- Admins see the offerings in *Standalone gift offerings*, may record full or partial refunds made outside the app (reason mandatory, audited), and report them apart from booking gifts (docs/04 §5, docs/12 §3.10).
- The booking-level gift of §5.7a is unrelated and unchanged.

### 5.8 Mobile number; no OTP

- No OTP, SMS verification gateway or participant login will be implemented.
- During initial registration, the user enters the primary mobile number and re-enters it. The system rejects a mismatch after normalisation.
- Re-entering the number is a typo check only; it does not verify ownership or authenticate the user.
- The registered mobile number is used to find booking records.
- Multiple bookings may be associated with the same mobile number; each booking has its own unique booking reference.
- Public lookup accepts the registered mobile number without OTP.
- Public lookup must show exactly the approved fields: participant name, church name, place, payment status and accommodation details. Do not expose age, gender, full payment instrument data, gateway secrets or unrelated admin notes.
- Since a mobile number is not proof of identity, this lookup creates a privacy risk. Apply rate limiting, abuse monitoring, HTTPS, generic no-match responses and a privacy notice. The organising team must explicitly accept that anyone who knows the number may see the listed fields.

### 5.9 Email and notifications

- Email is optional.
- If supplied, booking details and payment receipt/confirmation are sent to the supplied email address after backend state is established.
- If no email is supplied, the user still sees a booking result and reference on screen and can save/print the receipt if available in the immediate confirmation flow.
- No WhatsApp notification or sharing functionality will be implemented.
- Email failure does not reverse a successful payment or booking. Admin can see delivery status and retry.
- Public website and transactional email content must support English and Tamil. The selected website language should be retained for the email where practical.

### 5.10 Room-wise inventory and manual allocation

- Admin creates and manages accommodation buildings/areas, floors and rooms.
- Each room has a name/identifier, gender allocation, bed quantity, floor-mat quantity, shared physical capacity, active status and optional notes.
- Bed quantity and floor-mat quantity are separate type-specific inventory limits. In addition, beds and floor mats share one physical room capacity. Each allocated participant consumes one occupant slot regardless of whether they use a bed or mat, unless the organiser later supplies a different capacity-unit rule.
- An allocation is valid only when the selected accommodation type has remaining stock AND the room shared occupant capacity has a free slot.
- Room gender assignment and participant gender options must follow the organiser-approved policy. Mixed-gender family exceptions, if any, are handled only by authorised admin according to a documented rule.
- Admin manually assigns each participant to a room. The system does not auto-assign rooms.
- Allocation is night-specific. A participant staying both nights must have valid capacity for both nights; the admin may assign the same or different rooms across nights.
- Public checkout reserves capacity by night and eligible gender pool for five minutes. It does not promise a specific room.
- After successful payment, the reservation becomes a paid, unassigned accommodation requirement until admin allocates a room. Admin allocation must decrement available shared room capacity for the relevant night(s).
- The portal must distinguish capacity, temporary holds, paid/unassigned requirements, allocated occupants and remaining availability.

### 5.11 Five-minute checkout hold

- Required accommodation capacity is held for five minutes when a booking enters payment checkout.
- If payment is not confirmed within five minutes, the hold expires and capacity is released.
- The expiry process must be reliable and safe under concurrent requests.
- If Razorpay reports a successful payment after the hold has expired, the booking must enter a payment/inventory exception state for admin review. Do not silently overbook or automatically confirm unavailable accommodation.
- Registration fee payment and accommodation availability must be reconciled together; the exact exception resolution policy is listed in Open Questions.

### 5.12 Razorpay payment

- Razorpay is the selected payment gateway.
- Full payment only; no partial payment, deposit or instalment.
- Backend creates the Razorpay order using the server-calculated amount.
- Backend verifies payment signature and/or server-side payment/order status according to Razorpay's current integration requirements.
- Configure and verify Razorpay webhooks. Webhook processing must be idempotent.
- A browser redirect/client-side callback alone must never mark a booking paid.
- Store gateway order ID, payment ID, amount, currency, status, timestamps and verification metadata. Never store card numbers, CVV or UPI PIN.
- Payment reconciliation must identify pending, failed, successful, duplicated and late-success transactions.

### 5.13 Booking changes, cancellation and refunds

- Users cannot modify submitted bookings themselves.
- There is no public cancellation form.
- Only authorised admins can modify or cancel a booking/participant.
- Admin handles refunds manually outside the automatic booking flow.
- The system records cancellation reason, affected participant(s), amount to refund, refund status, processing date, external refund reference and admin user.
- Admin changes that affect attendance or accommodation must validate capacity and recalculate the booking. Any additional amount or overpayment is handled manually and recorded; no automatic partial-payment workflow is included.
- Refund eligibility, amount rules and deadline are not yet specified and must be approved before launch.

### 5.14 Price lock

- Admin configures adult/child registration fees, Bed/Floor Mat gross rates and MGH subsidies before the public website goes live.
- Once the public website goes live, price configuration becomes read-only, even if the registration start date is later. Admin cannot change prices through the portal.
- Each booking stores a pricing version and per-participant price snapshot.
- Inventory and room capacity can still be updated operationally after launch; price lock does not freeze inventory.

## 6. Functional requirements

### 6.1 Public registration

- Show the event dates, registration window, venue/organiser details and admin contact information.
- Support English and Tamil.
- Accept the primary mobile number twice and reject mismatches.
- Accept optional email and additional mobile number.
- Allow multiple participants under one booking.
- Require participant name, age, gender, church name and place.
- Provide “Use the same church name and place for all participants”; copy values to all participants and allow individual overrides before final submission.
- Capture actual attendance dates for each participant from 15, 16 and 17 January 2027.
- Ask each participant whether accommodation is required.
- If accommodation is required, collect Bed/Floor Mat and one/both nights; if one night, user must choose 15 January night or 16 January night.
- Allow optional accommodation preference text; do not guarantee preferences.
- Show current availability without exposing fabricated or stale numbers.
- Show participant-wise and booking-level pricing, including gross value, subsidy and payable.
- Require acceptance of terms, privacy notice and cancellation/refund policy before payment.
- Require full payment through Razorpay.
- Provide a clear payment-pending/verifying screen and do not show success until backend verification.
- Show booking reference, payment status, amount paid, participant count and accommodation summary after confirmation.
- Provide a printable/downloadable receipt in the immediate successful confirmation flow.
- Provide a clear admin contact route for payment questions.

### 6.2 Public booking lookup

- Accept the registered mobile number only; no OTP.
- Return matching booking(s) for that mobile number.
- Show participant name, church name, place, payment status and accommodation details.
- Do not show age, gender, full payment instrument information, admin-only notes or unrelated personal data.
- Display admin contact details for payment-status concerns.
- Apply rate limiting, abuse monitoring and generic no-match responses.

### 6.3 Public convenience features

- Mobile-first responsive layout.
- English/Tamil language toggle; retain language choice during the journey.
- Clear live accommodation availability by night and type, based on backend inventory.
- Save/print receipt from the successful payment result.
- Booking lookup by mobile number.
- Preserve form progress during normal step navigation and recoverable validation errors.
- Where a pending booking is still within its five-minute hold, allow the user to return to its payment step. If the hold has expired, revalidate inventory and create a new valid checkout attempt; never reuse an expired hold.
- No WhatsApp buttons, WhatsApp sharing or OTP screens.

### 6.4 Admin portal

- Require secure admin login and role-based permissions.
- Dashboard: bookings, participants, adult/child counts, payment totals/status, bed/mat demand by night, unassigned accommodation requirements, room capacity and subsidy totals.
- Search/filter bookings by booking reference, mobile, participant, church, attendance date, accommodation, payment status and booking status.
- View full booking and participant details, payment records, pricing snapshot and allocation history.
- Edit participant/attendance/accommodation details; validate inventory and record audit history.
- Create and manage buildings/areas, floors and rooms.
- Set room gender allocation and shared physical capacity.
- Manually assign participants to rooms per night and update/reassign allocations.
- View unassigned paid accommodation requirements by night, gender and type.
- Cancel bookings or individual participants; record manual refund details.
- Review Razorpay orders, payments, webhook events and reconciliation exceptions.
- Configure pricing before public go-live; price fields become read-only from the moment the public website goes live.
- Open/close registration and see the configured opening/closing dates.
- Export authorised reports to CSV/Excel.
- Maintain audit logs for changes to bookings, rooms, allocations, cancellations, refunds and registration settings.

### 6.5 Reports

- Booking and participant register.
- Adult/child totals based on entered age.
- Attendance-date headcount per day.
- Church/place summary.
- Accommodation demand by night and type.
- Room-wise occupancy and remaining shared capacity by night/gender.
- Paid but unassigned accommodation list.
- Payment collection and Razorpay reconciliation.
- Gross value, MGH subsidy and participant payable.
- Cancellation and manual refund report.
- CSV/Excel export with permission checks.

## 7. Non-functional requirements

### 7.1 Usability and accessibility

- Mobile-first responsive design; desktop admin layouts may use tables and multi-column views.
- Clear step-by-step registration, large touch targets, visible labels and inline validation.
- Accessible keyboard navigation, focus indicators, contrast and error messages.
- Do not rely on colour alone for statuses.
- Use explicit wording to distinguish attendance dates from overnight accommodation.
- Display dates unambiguously (e.g. 15 January 2027) and amounts in INR.

### 7.2 Security and privacy

- Admin portal requires secure authentication and role-based authorisation.
- HTTPS for all traffic.
- Server-side validation and normalisation of all inputs.
- Rate limit public booking lookup and registration endpoints.
- Public mobile-only lookup is not authentication; show only the explicitly approved fields and display a privacy notice explaining that anyone who knows the mobile number may retrieve them.
- Protect Razorpay keys/secrets in backend environment configuration; never expose them to frontend code.
- Verify Razorpay signatures/webhooks server-side.
- Audit sensitive admin actions.
- Define data retention and access policy for participant information.

### 7.3 Reliability and integrity

- Backend is authoritative for price, booking, payment and inventory.
- Five-minute holds and room capacity must be transaction-safe under concurrency.
- Payment webhooks and callbacks must be idempotent.
- Late successful payments after hold expiry must be placed in an admin-review exception state.
- Email delivery failure must not alter payment/booking status.
- Backups and recovery procedures are required.

### 7.4 Performance

- Public pages should load quickly on mobile networks.
- Paginate admin lists and use server-side filtering.
- Use backend aggregates for dashboard and report totals.

## 8. Conceptual business entities

- Booking: unique reference, primary mobile, optional email/additional mobile, status, totals, language, timestamps.
- Participant: booking, name, entered age, derived category snapshot, gender, church, place, attendance dates, accommodation requirement.
- AccommodationNight: 15 January night or 16 January night.
- AccommodationType: Bed or Floor Mat.
- Building/Area, Floor, Room: hierarchy, room gender allocation, bed quantity, floor-mat quantity, shared physical capacity, active status.
- InventoryHold: booking/payment attempt, night, gender capacity pool, quantity, expiry and status.
- AccommodationRequirement: participant, type, selected nights, payment/allocation status.
- AccommodationAllocation: participant, room, night, type, admin user, status and timestamps.
- PricingConfiguration: adult/child fees, accommodation gross rates, subsidies, version and locked state.
- BookingPriceSnapshot: participant and booking-level gross, subsidy and payable values.
- Payment: Razorpay order/payment identifiers, amount, currency, status, verification and webhook metadata.
- Refund: manually processed amount, status, date, external reference, reason and admin user.
- AdminUser, AuditLog and EmailNotificationLog.

## 9. High-level acceptance criteria

1. Registration is available only during the configured registration window and while the admin registration switch is open.
2. A booking contact can register multiple participants without an account or OTP.
3. Re-entered mobile number must match the original after normalisation.
4. Age 0–12 is Child and age 13+ is Adult, based on the entered age.
5. Each participant selects actual attendance dates from 15, 16 and 17 January.
6. Attendance dates do not determine accommodation nights or change registration fee.
7. A one-night accommodation selection reserves only the selected night; a two-night selection reserves both nights.
8. Bed and mat occupants share the same room capacity limit.
9. Admin manually assigns rooms; the public user cannot select a room.
10. A five-minute hold expires and releases capacity when payment is not confirmed in time.
11. Razorpay payment is confirmed only after backend verification.
12. A late payment after hold expiry is flagged for admin review and cannot cause silent overbooking.
13. Gross accommodation, MGH subsidy and participant payable are calculated and stored separately.
14. Public lookup by mobile number shows only the approved participant name, church, place, payment status and accommodation details.
15. Admin can modify/cancel bookings and record manual refunds; users have no modification or cancellation form.
16. Email is optional; absence or delivery failure does not block booking.
17. Website supports English and Tamil.
18. Prices are editable before public go-live and read-only from the moment the website goes live.

## 10. Risks and controls

| Risk | Impact | Control |
|---|---|---|
| Mobile-only lookup without OTP | Anyone knowing the number may see approved booking fields | Privacy notice, rate limiting, abuse monitoring, minimal approved fields; organiser acknowledges residual risk |
| Payment succeeds after five-minute hold expires | Payment received but accommodation capacity may no longer be available | Exception state, reconciliation and admin resolution; no silent overbooking |
| Concurrent checkout | Overbooking | Atomic/transactional capacity holds with expiry |
| Manual room allocation | Admin error or room capacity/gender mismatch | Server-side validation, clear unassigned queue and audit trail |
| Bed/mat shared capacity | Independent counters could overbook a room | One shared occupancy counter per room/night |
| Refund policy not defined | Participant disputes | Approve and publish refund policy before registration opens |
| Email failure | User misses details | Notification log/retry; booking remains valid |
| Registration closing time unclear | Late or premature closure | Confirm exact IST closing time and test automatic closure |

## 11. Remaining decisions

See `03-OPEN-QUESTIONS.md`. The business workflow is substantially defined, but unresolved operational and policy decisions must be settled before final database/API design and production launch.

## 12. Approval

This version reflects stakeholder answers received on 18 December 2026. It remains a review draft until the remaining decisions in `03-OPEN-QUESTIONS.md` are approved by the camp organising team.
