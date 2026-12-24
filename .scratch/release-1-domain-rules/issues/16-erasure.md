# 16: Erase an entity's data for a period

**What to build:** An administrator erases everything that shows where an entity was during a period, or all of it up to now. The data never comes back, and the erasure is complete only when Traccar's copy is gone too.

First check whether Traccar's API can delete positions for one tracker and period. If it cannot, completion waits for Traccar's 14-day retention to pass.

**Blocked by:** 09 (Trips and CSV exports); 11 (Crossing alerts with active hours)

**Status:** ready-for-agent

**Spec:** `../PRD.md`, user stories 38-42

- [ ] Positions, quarantined positions, crossings, alerts and exports for the period are gone, and so is the latest position if it falls inside it
- [ ] Data outside the period and the entity itself remain
- [ ] Sending the erased positions again stores nothing, not even in quarantine, including after the entity is deleted
- [ ] Another entity that used the same tracker keeps its data, in UTP and in Traccar
- [ ] The administrator can see whether the erasure is in progress or complete, and a failure in Traccar is retried
- [ ] The erasure is audited without coordinates; only administrators can request one
- [ ] Tests replace Traccar's API, including its failures

## Comments

2026-12-24: Traccar's API documents `DELETE /positions` with `deviceId`, `from` and `to`, all required: it deletes one device's positions in a period. Confirm against the version in use, including which timestamp the period filters.
