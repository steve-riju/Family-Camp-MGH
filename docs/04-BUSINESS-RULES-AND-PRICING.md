# Business Rules and Pricing

## Family Camp Booking System — MGH

| Field | Value |
|---|---|
| Event dates | 15–17 January 2027 |
| Currency | INR |
| Time zone | Asia/Kolkata (IST) |
| Status | Confirmed rules plus clearly marked approval items |

## 1. Registration window and attendance

- Registration opens 26 December 2026. The exact opening timestamp should be configured in IST; midnight is a proposed default unless organiser specifies otherwise.
- Registration closes on 15 January 2027 at 23:59 IST by default (confirmed 22 Dec 2026; accepted until 23:59:59 IST). The closing date/time is admin-configurable configuration; never hardcode it in application logic.
- The backend must reject new bookings outside the configured window, regardless of frontend state.
- Camp attendance dates are 15, 16 and 17 January 2027. Each participant selects actual attendance dates individually.
- Registration fee is fixed per participant and does not change based on attendance duration or number of selected days.

## 2. Participant age classification

| Entered age | Classification | Registration fee |
|---:|---|---:|
| 0–12 inclusive | Child | ₹100 |
| 13 and above | Adult | ₹200 |

Age is entered directly in completed years. Do not collect date of birth or calculate age against camp date. Reject negative, fractional or non-numeric ages. Self-entered age is not independently verified by the application.

## 3. Registration fees

| Participant class | Fee |
|---|---:|
| Adult | ₹200 |
| Child | ₹100 |

Registration fee is compulsory for every participant record, including a participant attending only one camp day. The booking contact is not automatically counted as a participant; whether the contact may also be a participant is pending approval. Recommended rule: add them as a participant to count and charge them.

## 4. Accommodation nights and rates

Accommodation is optional and is selected independently for each participant. The available overnight periods are:
- Night of 15 January 2027.
- Night of 16 January 2027.

The user may select either night or both nights. Attendance dates do not determine accommodation nights.

| Type | Gross price per night | MGH subsidy per night | Participant net per night |
|---|---:|---:|---:|
| Bed | ₹300 | ₹150 | ₹150 |
| Floor Mat | ₹100 | ₹100 | ₹0 |

Subsidy is shown transparently and is not added to the amount payable by the participant. The participant net amount is gross price less subsidy. The organiser bears the subsidy amount; reporting must distinguish gross charges, subsidy and participant collections.

## 5. Formulae

For each participant:

`Registration fee = Adult ? ₹200 : ₹100`

`Accommodation gross = sum(gross rate for each selected night)`

`Accommodation subsidy = sum(subsidy for each selected night)`

`Accommodation net = Accommodation gross - Accommodation subsidy`

`Participant payable = Registration fee + Accommodation net`

For the booking:

`Booking payable = sum(participant payable for all participants)`

All calculations must be performed by the backend in integer paise. Never use floating-point currency arithmetic. Save price/rule snapshots on the booking and participant/accommodation line items so future configuration changes cannot alter historical amounts.

### Voluntary full payment and gift offering (approved 26 Dec 2026)

- **Subsidy choice.** A booking with accommodation may choose to pay the full (gross) accommodation amount instead of receiving the MGH subsidy. The default is the subsidised amount. It is one choice per booking and applies to every participant with accommodation. Without accommodation there is no choice: it is ignored and stored as `false`. Registration fees never change.
- **Gift offering.** Optional, default ₹0, booking-level (never part of a participant's charge). The backend rejects negative amounts, decimals of paise, malformed values and amounts above a technical sanity ceiling (`app.booking.gift-max-paise`, default ₹1 crore). The ceiling is a typo/overflow guard, not a business limit.
- **Formula.** `Booking payable = registration + accommodation gross − applied subsidy + gift`. With the opt-out, applied subsidy = 0 and *subsidy waived* = the subsidy that would have applied. Otherwise subsidy waived = 0.
- The backend recalculates everything; the only amount the client sends is the gift. The Razorpay order amount equals the backend payable (one order).
- Admins may change both the choice and the gift through the D9 edit flow (reason, audit, new price revision, recorded difference). Earlier snapshots stay unchanged.
- **The gift is never refunded**, including on full cancellation. A whole cancellation keeps the gift as the booking's payable; refund caps exclude it.

Example (configured prices): adult bed 2 nights + child mat 1 night.
- Subsidised: ₹300 registration + ₹700 gross − ₹400 subsidy = **₹600**.
- Full amount: ₹300 + ₹700 = **₹1,000** (₹400 subsidy waived).
- Full amount with a ₹250.50 gift: **₹1,250.50**.

### Standalone gift offering (approved 26 Dec 2026, V14)

- **Independent of bookings.** No booking, participant, price snapshot or inventory is involved, and it never changes booking totals, collections or refund caps. Always available (not tied to the registration window).
- **Amount.** Required, whole paise, at least ₹1 (Razorpay minimum). Negative, zero, malformed, over-precise or above `app.gift-offering.max-paise` (default ₹1 crore, a technical guard, not a business limit) → `400 VALIDATION_ERROR`. The backend validates everything; the amount is the one the visitor chose, and the Razorpay order equals it.
- **Details.** Name (≤100), mobile (Indian mobile rules, decision 28) and email (≤254, validated only when given) are optional; blank = not given.
- **Success** only after the backend verifies the payment (checkout signature plus Razorpay fetch, or a signed webhook). Pending, failed and not completed offerings are never counted as collected.
- **Refunds** are recorded only (paid outside the app): one or more, each ≤ the remaining amount, with method, optional reference and a mandatory reason; audited. Status becomes *Partially refunded* or *Refunded*, and reports deduct them.
- Receipt numbers `GIFT27-XXXXXX` (prefix `app.gift-offering.receipt-prefix`).

## 6. Verified examples

| Participant | Accommodation | Nights | Registration | Gross stay | Subsidy | Net stay | Total payable |
|---|---|---:|---:|---:|---:|---:|---:|
| Adult | None | 0 | ₹200 | ₹0 | ₹0 | ₹0 | ₹200 |
| Child | None | 0 | ₹100 | ₹0 | ₹0 | ₹0 | ₹100 |
| Adult | Bed | 1 | ₹200 | ₹300 | ₹150 | ₹150 | ₹350 |
| Adult | Bed | 2 | ₹200 | ₹600 | ₹300 | ₹300 | ₹500 |
| Adult | Floor Mat | 1 | ₹200 | ₹100 | ₹100 | ₹0 | ₹200 |
| Adult | Floor Mat | 2 | ₹200 | ₹200 | ₹200 | ₹0 | ₹200 |
| Child | Bed | 2 | ₹100 | ₹600 | ₹300 | ₹300 | ₹400 |
| Child | Floor Mat | 2 | ₹100 | ₹200 | ₹200 | ₹0 | ₹100 |

Check: earlier illustrative figures that showed child two-night Bed gross as ₹700 or Floor Mat gross as ₹300 were arithmetic errors. Correct gross values are ₹600 and ₹200 respectively. Net participant payable remains ₹400 and ₹100.

## 7. Pricing administration and lock

- Admin configures registration fees, accommodation gross rates and subsidies before public go-live.
- The organiser must review and approve the full price table before launch.
- At public go-live, backend pricing configuration becomes locked.
- No admin UI or API may modify locked prices during the public registration period. This must be enforced server-side.
- Each booking stores the pricing version and itemised snapshots used at quote/booking time.
- A future correction after go-live requires a documented exceptional migration/decision, not an ordinary price edit. Such an exception process is not currently specified and requires organiser approval.

## 8. Payment rules

- Full payment only at initial public checkout; no deposit, instalment or partial payment.
- Payment is collected through Razorpay.
- The server creates the payment order and verifies payment signature/provider state.
- Browser callback alone does not establish payment success.
- Booking becomes confirmed only after backend verification or trusted webhook/reconciliation confirms full payment.
- Underpayment, unexpected currency, duplicate payment, amount mismatch or late success must be flagged for review.

## 9. Inventory rules

- Bed and Floor Mat use separate type stock but consume the same physical room capacity, assuming one capacity slot per person. This assumption requires organiser confirmation.
- Aggregate stock is tracked by accommodation type and night. Room-level stock is maintained separately for each room/night/type.
- A five-minute hold applies only when a booking requests accommodation.
- No-accommodation booking has no accommodation inventory hold or inventory countdown.
- Successful payment converts held quantity to paid-but-unallocated quantity; manual room assignment converts paid-unallocated quantity to allocated quantity.
- Room assignment is manual and gender-based. Exact gender options and mixed-family exceptions remain pending.
- Never allocate beyond aggregate type stock, room type stock or shared physical capacity.

## 10. Cancellation, refund and changes

Only admins can modify or cancel. Public self-service edits/cancellation are not supported. Refunds are manually executed outside the application and recorded in the application. Refund eligibility, deadlines, components, partial refunds and partial group cancellation remain unapproved. Post-payment increases/decreases also require an approved additional collection/refund/credit process. Until these rules are approved, the application must not invent an automatic refund calculation or promise refund eligibility.

## 11. Policy decisions still required

Refer to `03-OPEN-QUESTIONS.md`: exact close time; age verification at check-in; gender options and room exceptions; capacity unit; room-specific stock confirmation; late-payment resolution; refund/cancellation policy; post-payment adjustment policy; booking contact participation; accommodation sold-out behaviour; receipt/invoice requirements.
