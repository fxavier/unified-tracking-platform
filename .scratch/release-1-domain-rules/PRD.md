# Release 1 domain rules

Status: ready-for-agent

Amends `specification-1.2.0.md`. Where the two disagree, this document wins; everything it does not mention stays as in 1.2.0. Terms are defined in `CONTEXT.md`.

## Problem Statement

A fleet owner in Mozambique wants to know where their vehicles and assets are, and to be told when something is wrong. The approved specification leaves gaps that would let them down:

- An alert that nobody closes silently blocks every later alert of the same kind, so a theft can go unreported.
- Every crossing of every geofence would raise an alert, so people would learn to ignore them.
- A vehicle driving through an area without signal looks the same as one whose tracker was disabled, and a tracker disabled while parked goes unreported for 24 hours.
- Nothing says who receives alert emails, so a member could learn the location of a vehicle they are not allowed to see.
- A driver's data can only be erased by wiping the vehicle's whole history, and erased data can return.
- Nothing says what suspension does, why a member looked at history, or whether UTP's own staff can look at a customer's vehicles.
- "Device" means both the thing being located and the thing that reports.

## Solution

Members see each vehicle and asset with one clear position, reported by one source at a time. They choose which geofence crossings raise alerts and at what hours. Alerts about a condition end by themselves, and a new problem always raises a new alert. Only members with access to a vehicle are emailed about it.

Drivers' privacy is protected in practice: viewing history requires a purpose, erasure can target a period and is permanent, and UTP's staff see no locations unless the organization grants temporary access.

## User Stories

**Fleet and assignments**

1. As an organization administrator, I want to register vehicles, so that I can locate them.
2. As an organization administrator, I want to register assets such as generators and containers, so that I can locate things that are not vehicles.
3. As a manager, I want to assign a source to a tracked entity from a given moment, so that its positions are credited to the right entity.
4. As a manager, I want an overlapping assignment for the same source to be rejected, so that a position never belongs to two entities.
5. As a manager, I want an overlapping assignment for the same tracked entity to be rejected, so that its position does not jump between two trackers.
6. As a manager, I want to replace a broken tracker by ending one assignment and starting another, so that the vehicle keeps one continuous history.
7. As a manager, I want late positions credited to the entity that carried the tracker when they were recorded, so that moving a tracker does not corrupt history.

**Trips**

8. As a manager, I want to see a tracked entity's trips for a period, so that I know where it went and when.
9. As a manager, I want trips to include positions that arrived late, so that a coverage gap does not leave a trip wrong.
10. As a manager, I want to export trips as CSV, so that I can keep a fixed copy.
11. As a manager, I want a clear error when I request more than 31 days, so that I know to split the request.

**Geofences and crossings**

12. As a manager, I want to draw a geofence without triggering any alerts, so that I can set it up before anyone is notified.
13. As a manager, I want to turn alerts on for entry, exit or both, so that I hear only about crossings that matter.
14. As a manager, I want to limit a geofence's alerts to active hours, so that I learn when a truck leaves the depot at night but not during the day.
15. As a manager, I want active hours to cross midnight, so that 18:00 to 06:00 works as one window.
16. As a manager, I want active hours to follow my organization's time zone, so that they match the clock on my wall.
17. As a manager, I want every confirmed crossing recorded even when it raises no alert, so that I can check it later.

**Alerts**

18. As an operator, I want an offline, overspeed, low battery or power disconnected alert to resolve by itself when the condition ends, so that the list shows what is wrong now.
19. As an operator, I want to see when a condition alert started and ended, so that I know how long it lasted.
20. As an operator, I want a new alert when a condition returns, so that an old alert never hides a new problem.
21. As an operator, I want each crossing that raises alerts to raise its own, so that a second exit is never hidden by the first.
22. As an operator, I want to acknowledge an alert, so that colleagues know someone has seen it.
23. As an operator, I want acknowledging to have no effect on later alerts, so that I cannot silence a problem by accident.
24. As a manager, I want an offline alert only after a long silence, so that ordinary rural coverage gaps do not produce noise.
25. As a manager, I want to set a different offline threshold for a tracked entity, so that a truck on remote routes is treated differently from a city van.
26. As a fleet owner, I want an alert when a tracker loses external power, so that I learn within minutes that someone may have disabled it.

**Alert emails**

27. As a member, I want to turn alert emails on or off for myself, so that I get only what I will act on.
28. As an organization administrator, I want to change that setting for any member, so that the right people are informed.
29. As an organization administrator, I want members to receive emails only about tracked entities they can access, so that email does not bypass access rules.
30. As an organization administrator, I want a removed member's emails to stop immediately, so that former staff learn nothing more.
31. As a member, I want the email to name the vehicle, alert, geofence and time with a link to UTP, so that I can act quickly.
32. As a driver, I want no coordinates in alert emails, so that my location is not left in mailboxes that cannot be erased.

**Viewing history**

33. As a member, I want to choose a purpose from a short list once per session, so that stating it does not slow me down.
34. As a member, I want to see and change the current purpose, so that the record stays accurate.
35. As a member, I want to be asked again when I export, so that data leaving UTP is always explained.
36. As an organization administrator, I want the audit log to show who viewed which entity, for which period and purpose, so that I can answer a driver's complaint.
37. As a driver, I want no free text in that record, so that remarks about me are not kept for two years.

**Erasure**

38. As an organization administrator, I want to erase a tracked entity's data for a chosen period, so that I can meet one driver's request without losing everyone else's history.
39. As an organization administrator, I want to erase all of a tracked entity's data up to now, so that I can remove it completely.
40. As a driver, I want erased data never to return, so that the erasure is real.
41. As an organization administrator, I want erasure to leave other vehicles that used the same tracker untouched, so that one request does not damage unrelated records.
42. As an organization administrator, I want to see whether an erasure is still in progress or complete, so that I can answer the driver truthfully.

**Suspension**

43. As a platform administrator, I want to suspend an organization, so that a non-paying customer loses access.
44. As a member of a suspended organization, I want to be told why I cannot get in, so that I know what to do.
45. As an organization administrator, I want history recorded during the first 30 days of suspension to be there when access returns, so that a late payment does not leave a hole.
46. As a driver, I want recording to stop after 30 days of suspension, so that my data is not collected indefinitely for nobody.
47. As a driver, I want export and erasure to remain possible during suspension, so that my rights do not depend on someone else's bill.

**Support access**

48. As an organization administrator, I want UTP's staff to see none of our locations by default, so that I can trust the product.
49. As an organization administrator, I want to grant support access for 24 hours, so that support can see what I see when I need help.
50. As an organization administrator, I want to end support access early, so that it lasts no longer than needed.
51. As an organization administrator, I want each support view in my own audit log under the person's name, so that I know what was looked at.
52. As a platform administrator, I want to see when each tracker last reported without seeing where, so that I can answer most calls without asking for access.

## Implementation Decisions

**Vocabulary**
- The tracked entity type "device" becomes "asset". "Device" is used only for Traccar's own data, inside `integrations`.
- "Source" stays the general term, because phones become sources in Release 2. A tracker is a source.
- The event for a silent tracked entity is named after the entity, not the device.

**Fleet**
- Assignments of the same tracked entity must not overlap, enforced in the database in the same way as the existing rule for sources. Either overlap returns 409.
- A tracked entity gets an optional offline threshold, next to its existing speed limit.

**Trips**
- `reporting` calculates trips from positions on request. There is no trip table and no trip event.
- A trip report covers at most 31 days. The 7-day limit on raw history is unchanged.
- Retention and erasure need no trip-specific handling.

**Geofences**
- A geofence gets: alert on entry, alert on exit (both off by default) and optional active hours, made of days of the week and a start and end time. No active hours means always active.
- A window that crosses midnight belongs to the day on which it starts.
- Active hours are judged by when the crossing happened, in the organization's time zone. An organization gets a time zone, defaulting to Africa/Maputo.
- `geofencing` records every confirmed crossing. `alerts` decides whether it raises an alert.
- The rules of 1.2.0 for confirmation (2 consecutive positions), accuracy, silent first evaluation and late positions are unchanged.

**Alerts**
- Condition alerts: offline, overspeed, low battery, power disconnected. At most one is unresolved per tracked entity and type. UTP resolves it when the condition ends and records the time.
- Occurrence alerts: geofence entered, geofence exited. One per crossing, with no limit on unresolved ones. Processing the same crossing twice must not create a second alert.
- The endpoint for resolving an alert is removed. Acknowledging records who and when, and is independent of whether the condition has ended.
- `tracking` publishes an event when a condition starts and another when it ends. This keeps ADR-014: transitions only, never one per position.
- Offline defaults to 2 hours of silence with ignition on, and 24 hours with ignition off or unknown. Silence is measured from when the source last reported, even if it did not know where it was.
- Power disconnected applies only to sources that report it, and is conditional on the pilot (see Further Notes).

**Alert emails**
- Recipients are members only. A member has one setting for alert emails, on by default for the Admin and Manager roles and off for Operator. Viewers cannot receive them, because their role cannot read alerts.
- Membership, role, the setting and entity access are checked when the email is sent. The address is read from Keycloak at that moment and not stored in UTP.
- Emails contain the tracked entity's name, alert type, geofence name, time and a link. They never contain coordinates.

**Purpose**
- Purposes are: operations, incident, customer query, driver conduct, legal or privacy request.
- Every request for history, trips or an export must carry a valid purpose, or it is rejected with a validation error. The audit record stores the purpose as one of these values, never as free text.
- The web app remembers the choice until sign-out, shows it, and asks again for each export.

**Erasure**
- An erasure covers one tracked entity and a period that ends no later than the time of the request. "Everything" means from the beginning until the request.
- It removes positions, quarantined positions, crossings, alerts and exports for that period, and the latest position when it falls inside it. The tracked entity itself stays; deleting it is a separate action.
- The erased period is recorded together with the sources that were assigned during it. Ingestion checks this **before** any storage, quarantine included, and discards matching positions. It must keep working after the tracked entity is deleted, when its assignments no longer exist.
- In Traccar, only data of those sources within the assigned part of the period is removed.
- An erasure has a status and is complete only when Traccar's copy is gone too.

**Suspension**
- An organization records when it was suspended. While suspended, its members' requests are refused with an error that states the reason, and no alerts or emails are produced.
- Ingestion continues for 30 days from suspension, then discards positions without storing them. Retention keeps running throughout.
- A platform administrator can run an export or erasure for a suspended organization. The content is not shown to them, and the action is audited.
- Reactivation restores access at once. Alerts are not raised for what happened during suspension.

**Support access**
- By default a platform administrator sees only an organization's name, status and member count, and each tracker's identifier and last report time.
- An organization administrator grants support access. It lasts 24 hours, can be ended early, is read-only and excludes exports.
- This is the only exception to the rule that the selected organization must appear in the token's organization claim: an active grant is checked instead. Row-level security is unchanged; the tenant is set to the granting organization.
- Every view under a grant is audited in that organization's log with the staff member's identity. Viewing history under a grant also requires a purpose.

**General**
- Exports are stored in the database, not in the private bucket that 1.2.0 names (decided by the user on 2026-12-25).
- Every new tenant table follows ADR-012: organization identifier, forced row-level security and composite foreign keys.
- Schema changes go into the first migrations of the owning modules, since nothing has been deployed.

## Testing Decisions

A good test describes something a member, driver or administrator would recognise and would still pass if the internals were rewritten. It does not inspect tables, internal classes or published events.

- **One seam: the backend's HTTP API.** Tests submit positions through the Traccar ingestion endpoint and observe results through the public API.
- **Real:** the whole backend and PostgreSQL + PostGIS in Testcontainers, on the production major version, connected with the restricted application role.
- **Replaced:** the clock, Traccar's API, Keycloak's tokens and user lookup, and outgoing email. Scheduled work is triggered after moving the clock, never by waiting.
- Row-level security and module-boundary checks required by 1.2.0 §10 remain. They are structural guards, not behaviour tests.
- 1.2.0 §10 also lists unit tests for the geofence state machine, trip detection and the permission matrix. For the behaviour in this document, those cases are covered through the HTTP seam instead.
- **Prior art:** the TASK-068 spike has a Testcontainers persistence test and a module-boundary test. There is no HTTP-level test yet, so the first one sets the pattern.

Behaviour that must be covered:

- An overlapping assignment is rejected for both the source and the tracked entity; back-to-back assignments are accepted.
- A late position changes a trip that was already reported.
- Two exits on different nights raise two alerts, even if the first was never acknowledged.
- A condition that ends and returns raises a second alert.
- Active hours across midnight: just before, at and after each boundary, including the change of day.
- A crossing outside active hours is recorded and raises no alert.
- The same batch delivered twice raises no second alert or email.
- No email goes to a member without access to the entity, a member removed before sending, or a Viewer. No email contains coordinates.
- History, trips and exports without a valid purpose are rejected; with one, the audit log shows it.
- After an erasure, resubmitting the same positions stores nothing, including in quarantine and after the entity is deleted. Another vehicle that used the same tracker keeps its data.
- Suspension on day 30 and day 31; access and history after reactivation.
- A platform administrator is refused without a grant, after it expires and after it is ended, and can never write or export.

## Out of Scope

- Two sources on one tracked entity at the same time, including backup trackers.
- Stored or versioned trips for billing or payroll.
- Drivers as entities, phones as sources and off-duty schedules (Release 2).
- Different alert settings per vehicle within one geofence.
- Choosing alert types per member, free-text email recipients, SMS and WhatsApp.
- Escalating or assigning alerts to people.

## Further Notes

**When this can start.** The work belongs to EPIC-002, 003, 004, 006, 007, 008 and 010. It cannot start until the TASK-068 result is approved and EPIC-001 is complete, and 1.2.0 §13 still applies: one EPIC at a time, in backlog order.

**To verify before relying on it**
- *Pilot (TASK-075):* unplug an FMC130 and capture what arrives through Traccar. If power loss is not reported reliably, drop the power disconnected alert.
- *Pilot:* measure real coverage gaps and correct the 2-hour offline default.
- *Traccar API:* check whether positions can be deleted for one tracker and period. If not, an erasure is complete only once Traccar's 14-day retention has passed.
- *Counsel:* the 30 days of recording during suspension, and how erasure applies to drivers. The customer contract must state the suspension rule.

**Not yet decided. Ask before implementing.**
- The battery level that counts as low, and the level at which the alert ends.
- Whether overspeed needs a minimum duration, so that a speed hovering at the limit does not raise repeated alerts.
