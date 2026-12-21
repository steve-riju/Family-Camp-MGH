# Family Camp Booking System — Requirements and Technical Design Pack

**Event:** 15–17 January 2027  
**Registration:** 26 December 2026(00:00) – 15 January 2027 (23:00)  
**Organiser:** Madurai Gospel Hall (MGH)  
**Language:** English and Tamil  
**Pack version:** 1.2  
**Status:** Stakeholder review / technical design proposal

## Documents

01-BRD.md
02-FUNCTIONAL-REQUIREMENTS.md
03-UI-UX-DESIGN-REQUIREMENTS.md
04-BUSINESS-RULES-AND-PRICING.md
05-USER-FLOWS.md
06-ADMIN-PORTAL-REQUIREMENTS.md
07-INVENTORY-AND-ACCOMMODATION.md
08-PAYMENT-GATEWAY-INTEGRATION.md
09-DATABASE-DESIGN.md
10-API-SPECIFICATION.md
11-SECURITY-AND-AUTHENTICATION.md
12-REPORTS-AND-ANALYTICS.md
13-DEPLOYMENT-REQUIREMENTS.md
14-TESTING-AND-ACCEPTANCE-CRITERIA.md
15-OPEN-QUESTIONS.md
16-SYSTEM-ARCHITECTURE-AND-TECHNOLOGY-DESIGN.md

## Confirmed system decisions

1. Mobile-first public booking website and admin portal.
2. English and Tamil.
3. No participant account and no OTP.
4. Primary mobile number is entered twice during registration; this is typo confirmation only.
5. Public booking lookup uses mobile number alone and shows participant name, church, place, payment status and accommodation details. This is a known privacy risk because the number is not verified.
6. One booking can contain multiple participants; multiple bookings may use the same mobile number.
7. Entered age is used directly: Child 0–12; Adult 13+.
8. Participants select actual attendance dates: 15, 16 and/or 17 January 2027.
9. Attendance dates and accommodation nights are independent.
10. Accommodation nights are 15 January and 16 January 2027.
11. Accommodation options are Bed and Floor Mat; one or both nights.
12. Room allocation is manual by admin and gender-based.
13. Bed and mat occupants share one physical room capacity; current design assumes one capacity slot per person.
14. Five-minute temporary inventory hold during checkout.
15. Full payment through Razorpay; backend verifies payment and processes signed webhooks.
16. Email is optional; booking details and receipt are sent if supplied. No WhatsApp integration.
17. Users cannot edit or cancel bookings; only admin can modify/cancel. Refunds are manually processed by admin and recorded.
18. Prices are configured before public go-live and locked after launch.

## Technical design notes

- Backend is authoritative for pricing, payment, booking state and inventory.
- Save booking-level and participant-level price snapshots.
- Reserve inventory atomically per night and type; do not rely on frontend availability checks.
- Five-minute holds are temporary and are not room assignments.
- Late Razorpay success after hold expiry must enter admin review; never silently overbook.
- Do not auto-assign rooms; show paid accommodation needs in an admin allocation queue.
- Validate room gender policy, type stock and shared capacity on every manual allocation.
- Public mobile lookup must be rate-limited and expose only approved fields.
- Email failure must not undo a verified payment.
- Admin changes, room allocations, cancellations and refunds must be auditable.
- Proposed stack: Angular + Java 21/Spring Boot + MySQL 8; this remains subject to approval.

## Before implementation/launch

Review `15-OPEN-QUESTIONS.md`. Important unresolved policy items include exact registration closing time, gender/family room rules, late-payment exception handling, refund policy, admin post-payment adjustment process, capacity rules, admin roles, receipt requirements, hosting, email provider and data retention.

## Suggested reading order

1. `01-BRD.md`
2. `15-OPEN-QUESTIONS.md`
3. `09-DATABASE-DESIGN.md`
4. `10-API-SPECIFICATION.md`
5. `16-SYSTEM-ARCHITECTURE-AND-TECHNOLOGY-DESIGN.md`
6. Remaining functional, UI, admin, inventory, payment, security, deployment and testing documents as they are completed.

package structure for backend proposed (can be modified upone requiremnet)
com.family.camp
│
├── config
├── security
├── common
│   ├── exception
│   ├── response
│   └── util
│
├── admin
├── booking
├── participant
├── accommodation
├── inventory
├── payment
├── notification
├── reports
│
└── FamilyCampBackendApplication.java