# UI/UX Design Requirements

## Family Camp Booking System — 15–17 January 2027

| Document field | Value |
|---|---|
| Version | 1.1 |
| Status | Updated stakeholder-review draft |
| Design priority | Mobile-first |
| Languages | English and Tamil |
| Registration window | 26 December 2026 – 15 January 2027 |

---

## 1. Design principles

1. Design public registration mobile-first; optimise the admin portal for efficient desktop/tablet operations while remaining responsive.
2. No participant account, password or OTP.
3. Re-enter the mobile number during registration to catch typing errors; clearly explain this is not identity verification.
4. Use progressive disclosure: show accommodation controls only when required.
5. Keep attendance dates separate from accommodation nights.
6. Show transparent participant-wise pricing: registration, gross accommodation, MGH subsidy and final payable.
7. Support English and Tamil throughout public flows and admin screens.
8. Use accessible labels, inline errors, keyboard support, visible focus and clear status text.

## 2. Public website information architecture

1. Camp landing page.
2. Registration — booking contact.
3. Participant details.
4. Attendance and accommodation.
5. Review and price summary.
6. Razorpay checkout.
7. Booking result / receipt.
8. Find my booking (mobile number only).
9. Contact/help, privacy and cancellation/refund policy.

## 3. Landing page

Display:

- Family Camp title and dates: 15–17 January 2027.
- Registration dates: 26 December 2026 to 15 January 2027.
- Venue and organiser details once confirmed.
- English/Tamil language toggle.
- Register now call to action while registration is open.
- Short explanation that one mobile number can register multiple participants.
- Registration and accommodation fee information.
- Bed/mat availability by night, subject to live backend inventory.
- Admin contact details for help/payment questions.
- Privacy notice and cancellation/refund policy.
- Registration open/closed state.

When registration is closed, disable new public bookings. Keep booking lookup and contact/help pages available.

## 4. Public registration flow

### Step 1 — Booking contact

| Field | Required | Behaviour |
|---|---|---|
| Primary mobile number | Yes | Validate supported Indian mobile format; normalise consistently |
| Re-enter mobile number | Yes | Must match primary number after normalisation |
| Email address | No | Validate format if supplied; used for booking details and receipt |
| Additional mobile number | No | Validate format if supplied |

Show a clear note: “We do not send an OTP. Re-entering your mobile number only checks for typing mistakes. Anyone who knows this number may be able to look up the booking information listed in our privacy notice.”

### Step 2 — Participants

Allow the booking contact to add multiple participant cards. Each participant requires:

- Name.
- Age in completed years (0 or greater).
- Gender (options to be confirmed by organiser).
- Church name.
- Place.

Age classification:

- 0–12: Child.
- 13 and above: Adult.
- Use the entered age directly; do not ask for date of birth or calculate age from a reference date.

Church reuse:

- Checkbox: “Use the same church name and place for all participants.”
- When enabled, copy the chosen church and place to all current participants and apply to new participants.
- Allow an individual participant to override the copied values before final submission.
- Warn before overwriting existing participant values.

### Step 3 — Attendance dates

For each participant, show three date choices:

- 15 January 2027.
- 16 January 2027.
- 17 January 2027.

The user selects the actual dates the participant will attend. Do not ask only for “number of days”. The selected dates do not automatically select accommodation nights and do not change the registration fee.

### Step 4 — Accommodation

For each participant ask: “Do you need accommodation?” Yes/No.

If No:
- Hide accommodation type and night selection.
- Charge registration fee only.

If Yes:
- Choose Bed or Floor Mat.
- Choose one night or both nights.
- If one night, explicitly select either “15 January night (15–16 January)” or “16 January night (16–17 January)”.
- If both nights, select both periods.
- Explain that room assignment is done manually by the camp admin team and that participants cannot select a room.
- Explain that room assignment follows the room's gender allocation and shared capacity.
- Optional accommodation preference text field; clearly state that preferences are requests, not guarantees.

Do not derive accommodation nights from attendance dates.

### Step 5 — Review and price summary

Participant-wise summary:

- Name and entered age/category.
- Selected attendance dates.
- Accommodation required or not.
- Bed/Floor Mat selection and selected night(s), if applicable.
- Registration fee.
- Gross accommodation amount.
- MGH subsidy.
- Accommodation payable after subsidy.
- Participant total.

Booking summary:

- Adult and child counts.
- Total participants.
- Attendance headcount by date.
- Bed and mat requirements by night.
- Gross total.
- Total MGH subsidy.
- Final amount payable.

Require the user to review details, accept the privacy/booking terms and cancellation/refund policy, then proceed to full payment.

### Step 6 — Five-minute inventory hold and payment

- On entering checkout, backend places a five-minute temporary hold on the required accommodation capacity for each selected night and applicable gender pool.
- Display a clear hold-expiry countdown or expiry timestamp. Do not imply that a specific room has been assigned.
- If the hold expires before payment is confirmed, show that availability must be checked again.
- Open Razorpay checkout for the exact backend-calculated amount.
- Full payment only; no partial payment option.
- After returning from Razorpay, show “Verifying payment” until backend verification completes.
- Do not show payment success based only on the browser redirect.
- If Razorpay confirms success after hold expiry, show a neutral “Payment received — accommodation confirmation requires admin review” state if the backend flags an inventory exception. Do not promise unavailable accommodation.

### Step 7 — Booking result and receipt

After verified payment, show:

- Booking reference.
- Payment status and amount paid.
- Participant count.
- Participant attendance summary.
- Accommodation type and selected nights; room allocation may be shown as “Pending admin allocation” until assigned.
- Email destination if supplied.
- Download/print receipt action in the immediate confirmation flow.
- Admin contact details for payment or booking questions.

If email was provided, send booking details and payment receipt. If not, the on-screen result must clearly instruct the user to save/print the booking reference and receipt. Email failure must not change booking status.

## 5. Public booking lookup

- Page title: “Find my booking”.
- Input: registered mobile number only. No OTP or password.
- Return all booking records associated with the entered number, where multiple bookings exist.
- For each booking, display only the approved fields:
  - Participant name.
  - Church name.
  - Place.
  - Payment status.
  - Accommodation details (type, selected night(s), and room assignment only if admin has assigned it).
- Do not display age, gender, payment instrument data, CVV, UPI details, gateway secrets or internal admin notes.
- Show a notice that mobile-number lookup is not identity verification and that anyone who knows the registered number may view these fields.
- Apply rate limiting and abuse monitoring; use a generic no-match response.
- Provide admin contact details for users with payment-status concerns.

## 6. Admin portal navigation

- Dashboard.
- Bookings.
- Participants.
- Accommodation buildings/areas.
- Floors.
- Rooms and shared capacity.
- Night-wise inventory and temporary holds.
- Paid/unassigned accommodation queue.
- Manual room allocations.
- Payments and Razorpay reconciliation.
- Cancellations and manual refunds.
- Reports and exports.
- Pre-launch pricing configuration (read-only after launch).
- Registration settings/open-close control.
- Admin users and roles.
- Audit log.

## 7. Admin dashboard

Show:

- Total bookings and participants.
- Adult/child totals based on entered age.
- Attendance headcount for 15, 16 and 17 January.
- Confirmed, pending, cancelled and exception bookings.
- Razorpay payments received, pending and failed.
- Total gross amount, MGH subsidy and participant payable collected.
- Bed/mat requirements by night.
- Paid accommodation awaiting room allocation.
- Room shared capacity, allocated occupants, active holds and remaining availability by night/gender.
- Refunds requiring manual processing or recording.

All figures must come from backend aggregates.

## 8. Admin booking detail

Display:

- Booking reference and primary contact mobile.
- Optional email and additional mobile.
- Booking status and payment status.
- All participants and their entered age/category.
- Attendance dates for each participant.
- Accommodation type and selected nights.
- Assigned room per night, or “Unassigned”.
- Registration, gross accommodation, MGH subsidy and payable breakdown.
- Razorpay order/payment references and verification state.
- Email notification delivery status.
- Admin change history.
- Cancellation and manual refund records.

Admin actions must be permission-controlled. Confirm destructive and financially consequential actions. Record the acting admin, timestamp, before/after values and reason where appropriate.

## 9. Room and inventory screens

- Hierarchy: building/area → floor → room.
- Each room shows identifier, gender allocation, bed stock, floor-mat stock, shared physical capacity, allocated occupants, active holds, remaining capacity and active/inactive status.
- Bed and mat stock are tracked separately, but both types consume the same shared room capacity. An assignment must pass both the type-specific stock check and the shared occupant-capacity check.
- Show occupancy separately for 15 January night and 16 January night.
- Provide filters by night, gender allocation, building, floor and room.
- Show a queue of paid accommodation requirements awaiting manual room assignment.
- Admin manually assigns or reassigns participants to rooms per night.
- Validate gender allocation and shared capacity before saving.
- Reassignment and manual overrides require an audit record and reason.

## 10. Pricing configuration screen

Before the public website goes live, authorised admin configures:

- Adult registration fee.
- Child registration fee.
- Bed gross price per night.
- Bed MGH subsidy per night.
- Floor Mat gross price per night.
- Floor Mat MGH subsidy per night.

Show participant payable preview for one and two nights. Validate non-negative values and prevent subsidy exceeding gross price unless a documented exception is approved.

When the public website goes live:

- Publish and lock the pricing version.
- Disable all price editing in the admin portal.
- Display locked status and publication timestamp.
- Preserve the applicable pricing snapshot on every booking.
- Inventory and room capacities remain editable; price lock must not block operational inventory updates.

## 11. Payment and refund screens

- Show Razorpay order ID, payment ID, amount, currency, status and timestamps.
- Distinguish pending, failed, successful, late-success/exception and refunded states.
- Show webhook verification/reconciliation state.
- Admin can record a manual refund with amount, date, external reference, reason and status.
- Do not represent a manually recorded refund as gateway-confirmed unless evidence/status has been checked.

## 12. Language and content

- Public website and admin portal support English and Tamil.
- Language toggle must be available and selection should persist during the session.
- Translate all labels, instructions, validation errors, payment states, booking status and key email templates.
- Dates must be explicit, e.g. “15 January 2027”.
- Use consistent INR formatting.
- Organiser must review Tamil translations before launch.

## 13. Responsive requirements

### Mobile public website

- Single-column registration flow.
- Large controls and clear step progress.
- Expandable participant cards.
- Sticky booking total only if it does not obscure controls.
- Avoid wide tables; use stacked price summaries.
- No horizontal scrolling at common mobile widths.

### Tablet/desktop

- Participant form and summary may use two columns.
- Admin lists use sortable columns, filters and pagination.
- Room allocation may use a visual room/occupancy grid if it remains accessible and usable.

## 14. UX acceptance checklist

- Complete registration on mobile without horizontal scrolling.
- Add multiple participants and remove a participant before final submission.
- Re-entered mobile number mismatch is clearly explained.
- No OTP or WhatsApp actions appear.
- English/Tamil language toggle works throughout public and admin screens.
- Age 0–12 displays Child; age 13+ displays Adult.
- Attendance dates are actual date selections, separate from accommodation nights.
- One-night choice clearly distinguishes the 15 January night from the 16 January night.
- Bed and mat selection uses shared room capacity in availability messaging.
- Five-minute hold expiry is communicated clearly.
- Price breakdown shows gross, subsidy and payable.
- Razorpay return displays verifying state until backend confirmation.
- Paid booking shows receipt and room-allocation pending state where relevant.
- Mobile-only lookup shows only the approved fields and privacy warning.
- Optional email does not block registration.
- Admin can manually allocate rooms and the portal reflects the allocation.
- Admin cannot edit prices after registration goes live.

---
