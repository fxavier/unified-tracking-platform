# 05: Register vehicles, assets and trackers

**What to build:** An administrator or manager registers vehicles, assets and trackers, and assigns a tracker to a vehicle or asset from a given moment.

**Blocked by:** 04 (Sign in to an organization)

**Status:** ready-for-agent

**Spec:** `../PRD.md`, user stories 1-6

- [ ] Vehicles and assets can be added, edited, listed and archived; a plate is unique within an organization
- [ ] A tracker can be registered and revoked. Registering an identifier already in use is refused without revealing which organization has it
- [ ] An overlapping assignment is rejected with 409 for the same source and for the same tracked entity
- [ ] Ending one assignment and starting another at the same moment is accepted
- [ ] The word "device" does not appear in the API or the interface
