# Open Questions and Decisions Register

## Family Camp Booking System

| Field | Value |
|---|---|
| Version | 1.1 |
| Status | Stakeholder reviewed |
| Last updated | 18 December 2026 |

## 1. Confirmed decisions (not open questions)

| Area | Confirmed decision |
|---|---|
| Event | 15–17 January 2027 |
| Registration window | 26 December 2026 00:00 IST through 15 January 2027 23:59 IST (closing time confirmed 22 Dec 2026; admin-configurable) |
| Age | User-entered age; Child 0–12 inclusive, Adult 13+ |
| Attendance | Select actual attendance dates from 15, 16 and 17 January |
| Attendance pricing | Registration fee is the same regardless of attendance duration |
| Accommodation nights | 15 January night and 16 January night |
| Attendance/accommodation | Independent selections; do not infer one from the other |
| Accommodation duration | One night or both nights; user selects the specific night(s) |
| Accommodation types | Bed or Floor Mat |
| Room hierarchy | Building → Floor → Room |
| Room allocation | Admin manually assigns participants and updates the portal |
| Gender | Room-wise gender-based allocation; exact options and family exceptions remain open |
| Shared capacity | Bed and mat occupants share room physical capacity |
| Hold duration | Five minutes |
| Payment | Full payment only through Razorpay |
| Public mobile | Enter twice at registration; no OTP or ownership verification |
| Public lookup | Mobile number alone; show participant name, church, place, payment status and accommodation details |
| Email | Optional; booking details and payment receipt sent if provided |
| WhatsApp | Not used |
| Languages | English and Tamil |
| Booking modification | Admin only |
| Cancellation | Admin only; no public cancellation form |
| Refund | Admin processes manually; system records the refund |
| Price configuration | Admin configures before go-live; price changes locked after website goes live |

## 2. Open decisions requiring organiser approval

### Critical

1. **Exact registration closing time:** **Resolved 22 Dec 2026** — 15 January 2027 23:59 IST by default (accepted until 23:59:59 IST); the admin can change it.
2. **Gender options:** Confirm the exact gender choices on participant forms and the room policy codes available to admins.
3. **Mixed-gender family allocation:** Confirm whether parents/guardians and children of different genders may share a room, who approves exceptions and how those exceptions are recorded.
4. **Late successful Razorpay payment:** Approve the resolution when payment is verified after the five-minute hold expires and the requested inventory has been released or taken by another booking. Recommended: flag for admin review, never overbook, then offer available alternative or manually refund according to policy.
5. **Refund policy:** Confirm refund eligibility, deadlines, refundable registration/accommodation components, partial refunds and whether a single participant can be cancelled from a group booking.
6. **Admin changes after payment:** If an admin adds a participant or increases accommodation cost, confirm how extra payment is collected. If the amount decreases, confirm whether the difference is manually refunded or recorded as credit. The current public checkout supports full payment only.

### High

7. **Capacity unit:** The design assumes each bed occupant and each mat occupant consumes exactly one shared physical room-capacity slot. Confirm this is correct; otherwise define separate capacity units/weights.
8. **Room stock model:** Confirm whether admins must enter separate bed stock and mat stock per room per night, in addition to shared physical capacity. Recommended: yes.
9. **Room assignment per night:** Confirm whether a participant staying both nights may be assigned to different rooms on each night. Recommended: allow this, but show both assignments clearly.
10. **Booking contact:** Confirm that the primary booking contact may also attend, but must be added as a participant to be counted and charged. Recommended: yes.
11. **Additional mobile number:** Confirm whether this is a secondary booking contact or an emergency contact. If emergency contact, collect contact person's name and relationship.
12. **Email notifications:** Confirm whether admin modifications, cancellations and refund records should also trigger emails when an email address is available. Recommended: send material updates.
13. **Registration when accommodation is full:** Confirm whether users may continue registering without accommodation after all bed/mat capacity is exhausted. Recommended: yes, unless overall registration is closed or a separate participant cap is reached.
14. **Capacity changes after launch:** Confirm whether admins may change room capacity/stock after launch. Recommended: permit carefully audited capacity corrections only if they do not invalidate active holds, paid commitments or existing room allocations.

### Medium

15. **Receipt format:** Confirm whether a basic payment receipt is sufficient or a formal tax invoice is required. If formal, provide legal organiser name/address and tax details if applicable.
16. **Admin roles:** Confirm whether V1 has one admin role or separate booking, accommodation and finance roles.
17. **Duplicate participants:** Confirm whether duplicate detection should warn admins only or block suspected duplicates. Recommended: warn, do not auto-merge.
18. **Church reuse:** Confirm that the checkbox copies church/place to all participants while allowing individual edits before submission.
19. **Email language:** Confirm that emails should follow the selected booking language (English/Tamil). Recommended: yes.
20. **Venue and public contact details:** Provide venue address, organiser contact number(s), help email and camp information text.
21. **Data retention:** Confirm how long participant, payment, refund, audit and email records should be retained, and who may export them.
22. **Hosting and email provider:** Select production hosting/database hosting and a verified email sender/provider.
23. **Technology stack:** Approve the proposed Angular + Java 21/Spring Boot + MySQL 8 stack or provide the required alternative.

## 3. Known risks and required controls

1. **Public mobile lookup is not authentication.** Anyone who knows/guesses a registered mobile number can see the approved fields. This is an explicitly accepted product behaviour, but must be disclosed. Use strict rate limiting, generic responses, abuse monitoring and do not expose email, full phone number, age, gender, payment identifiers or admin notes.
2. **No OTP means no ownership proof.** Re-entering the mobile number only detects typing errors. It cannot prevent a person from registering another person's number.
3. **Five-minute hold race/late payment.** Payment may succeed after inventory is released. Use webhook/reconciliation and admin review; never overbook silently.
4. **Manual room allocation risk.** Validate gender policy, type stock and shared capacity on every save; maintain audit history.
5. **Manual refunds need policy.** The application records refunds but cannot decide eligibility until organiser policy is approved.
6. **Manual admin workload.** No public edits/cancellations means admin contact details and response process must be visible.
7. **Self-entered age.** Age cannot be independently verified by the system; decide whether any proof is required at check-in.
8. **Email delivery is not guaranteed.** Payment confirmation must remain available in the portal/lookup even if email delivery fails.

## 4. Recommended defaults (all approved)

| Topic | Recommended default |
|---|---|
| Closing time | 11:59 PM IST on 15 January 2027, unless check-in requires earlier closure |
| Capacity unit | One occupant slot per person for either Bed or Floor Mat |
| Room stock | Per room, per night, separately for Bed and Floor Mat |
| Booking contact attendance | Contact must be added as a participant |
| Duplicate detection | Warn admin; no automatic merge |
| Email updates | Send booking, payment receipt, room allocation and material admin changes if email exists |
| No accommodation availability | Permit registration without accommodation if organiser approves |
| Admin changes | Require reason and audit; show financial impact before saving |
| Late paid booking | Admin review; alternative allocation or manual refund, no silent overbooking |

## 5. Pre-launch approval checklist

- [x] Exact registration closing time (IST): 15 January 2027 23:59 IST default, admin-configurable (confirmed 22 Dec 2026).
- [ ] Gender options and mixed-gender family/guardian exception policy.
- [ ] Confirm one occupant slot per bed/mat user.
- [ ] Confirm room-specific bed/mat stock per night.
- [ ] Late successful payment after hold expiry procedure.
- [ ] Cancellation/refund policy, including partial group cancellation.
- [ ] Admin post-payment modification financial process.
- [ ] Whether two-night participants may move rooms between nights.
- [ ] Whether booking contact can also be a participant.
- [ ] Additional mobile number purpose.
- [ ] Email triggers and preferred language.
- [ ] Registration policy when accommodation is sold out.
- [ ] Receipt versus formal invoice.
- [ ] Admin roles and permissions.
- [ ] Venue and public contact details.
- [ ] Data retention and backup retention.
- [ ] Hosting, email provider and final technology stack approval.
- [ ] Privacy notice for unauthenticated mobile-number lookup.
