# Inventory and Accommodation Management

## Family Camp Booking System

## 1. Scope and terminology

Accommodation is optional and requested per participant for the night of 15 January 2027, the night of 16 January 2027, or both. Accommodation types are Bed and Floor Mat. Attendance dates (15–17 January) are separate and must never be used to infer overnight stays.

Key quantities:
- **Total:** configured saleable quantity for a night/type.
- **Held:** temporarily reserved during the five-minute checkout window.
- **Paid-unallocated:** paid participant requests awaiting manual room assignment.
- **Allocated:** participants assigned to rooms.
- **Available:** `total - held - paid-unallocated - allocated`.

## 2. Inventory hierarchy

Physical room hierarchy:

`Building → Floor → Room`

Each room has:
- Room identifier/name and parent floor/building.
- Active/inactive state.
- Gender policy code (values and exception rules pending approval).
- Shared physical capacity.
- Bed stock and Floor Mat stock per camp night.

Aggregate inventory is also maintained by camp night and accommodation type. The aggregate pool prevents overbooking before a specific room has been assigned. Room-level stock is the later destination for manual allocation. Aggregate pool totals must reconcile to the sum of room-level saleable type stock, subject to approved operational rules.

## 3. Capacity model

Current design assumption: one person using a Bed consumes one physical capacity slot; one person using a Floor Mat also consumes one physical capacity slot. Both types draw from the same room capacity. Thus, for a room/night:

`bed allocated + mat allocated + other occupants counted by policy <= room physical capacity`

Additionally:

`bed allocated <= room bed stock`

`mat allocated <= room mat stock`

This one-person/one-slot assumption and the need for separate room-level bed/mat stock must be confirmed by the organiser. Do not implement fractional or weighted capacity without an approved alternative model.

## 4. Night-level inventory

Maintain separate inventory for:
- 15 January night.
- 16 January night.

A two-night participant consumes one unit of their selected type on each night. Availability on one night does not imply availability on the other. A participant may select Bed on one night and Floor Mat on another only if product requirements explicitly allow it; current form design selects one accommodation type per participant and nights, so the proposed default is same type for all selected nights. Confirm if per-night type choice is required.

## 5. Five-minute inventory hold

- Create a hold only if at least one participant has an accommodation request.
- Hold duration is five minutes from server-recorded hold creation/expiry timestamp.
- Hold requested quantity by night and type in an atomic database transaction.
- Do not trust frontend availability checks.
- Concurrent requests must not reserve more than available quantity.
- Expire holds using server time and a scheduled worker plus opportunistic expiry checks during reservation.
- Hold state changes must be idempotent.
- A booking with no accommodation has no inventory hold, no inventory countdown and no inventory reservation row.

When payment is verified while the hold remains valid, convert held quantity to paid-unallocated quantity. The paid request remains committed to aggregate inventory until assigned to a room or otherwise resolved under approved cancellation policy.

## 6. Payment and inventory state transitions

| Event | Inventory transition |
|---|---|
| Accommodation booking created | available → held |
| Verified full payment before hold expiry | held → paid-unallocated |
| Hold expires without verified payment | held → available |
| Admin assigns participant to room | paid-unallocated → allocated |
| Admin reassigns room | old room allocation released and new allocation created atomically; aggregate remains allocated |
| Approved cancellation | release applicable held/paid/allocated quantity according to policy |
| Verified payment after hold expiry | do not automatically consume unavailable stock; flag payment review |

Payment status and booking status are separate from reservation state. A payment success does not guarantee that a late-expired inventory hold can be honoured.

## 7. Manual room allocation

The application must not automatically assign rooms. Admin allocation queue should list paid participants, selected night(s), requested type, gender-policy data required for eligibility and current allocation status.

For each participant/night assignment, backend must validate in one transaction:
1. Participant has a paid accommodation entitlement for that night/type.
2. Room is active and belongs to a valid building/floor.
3. Room gender policy permits the participant, including only approved exceptions.
4. Room has remaining stock for the requested type/night.
5. Shared physical capacity remains available.
6. No duplicate active allocation exists for the participant/night.

On success, persist allocation, admin actor, timestamp and optional reason; update counters atomically and write audit event. On failure, return a clear conflict reason without partial changes.

## 8. Two-night assignments and moves

The proposed data model supports independent room allocation for each night. This allows a participant to move rooms between nights if necessary. Organiser approval is pending. The admin UI should show night 1 and night 2 separately and warn when a participant has only one of two expected allocations.

## 9. Gender and family rules

Room allocation is gender-based, but the exact gender choices, room policy codes and mixed-gender family/guardian exceptions are not yet defined. The system must not invent these rules. Before implementation, the organiser must specify:
- Participant form gender options and whether “prefer not to say” exists.
- Room policy categories.
- Whether parents/guardians and children of different genders may share a room.
- Who may approve an exception and how it is recorded.
- How non-binary or unspecified entries are handled for room eligibility, if those values are offered.

Until approved, allocation rules must be configurable and fail safely rather than silently treating unknown values as eligible.

## 10. Inventory adjustments and exceptions

Capacity/stock adjustments after launch are not yet approved. Recommended controls: only authorised admins; reason mandatory; before/after values audited; reject reductions below active holds, paid-unallocated quantities or allocations; require a second confirmation for material changes. Any discrepancy between aggregate and room totals must create an operational alert and block unsafe allocations until reconciled.

## 11. Sold-out behaviour

If a selected night/type is sold out, show it as unavailable and let the user revise accommodation. Whether the user may proceed with registration without accommodation after accommodation sells out requires organiser approval. Do not automatically downgrade Bed to Mat or remove a night.

## 12. Operational reports

Provide night/type stock, holds nearing expiry, expired holds, paid-unallocated queue, room occupancy, room type stock usage, gender-policy exceptions, allocation/reallocation history and aggregate-vs-room reconciliation. Report quantities as people/slots, not beds or mats interchangeably unless the column explicitly identifies the type.
