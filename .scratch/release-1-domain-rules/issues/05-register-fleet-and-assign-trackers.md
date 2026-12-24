# 05: Register vehicles, assets and trackers

**What to build:** An administrator or manager registers vehicles, assets and trackers, and assigns a tracker to a vehicle or asset from a given moment.

**Blocked by:** 04 (Sign in to an organization)

**Status:** done

**Spec:** `../PRD.md`, user stories 1-6

- [x] Vehicles and assets can be added, edited, listed and archived; a plate is unique within an organization
- [x] A tracker can be registered and revoked. Registering an identifier already in use is refused without revealing which organization has it
- [x] An overlapping assignment is rejected with 409 for the same source and for the same tracked entity
- [x] Ending one assignment and starting another at the same moment is accepted
- [x] The word "device" does not appear in the API or the interface

## Comments

2026-12-24: Verified by HTTP tests. The screens were checked in Chrome together with ticket 06.
