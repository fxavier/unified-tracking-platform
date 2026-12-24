# 12: Offline alerts

**What to build:** Members are alerted when an entity has been silent for too long, and the alert resolves by itself when it reports again. This is the first condition alert and sets the pattern for the others.

**Blocked by:** 11 (Crossing alerts with active hours)

**Status:** done

**Spec:** `../PRD.md`, user stories 18-20, 24, 25

- [x] The default is 2 hours of silence with ignition on, and 24 hours with ignition off or unknown
- [x] A manager can set a different threshold for one entity
- [x] The alert resolves when a position arrives, and shows when it started and ended
- [x] Going silent again raises a new alert
- [x] At most one offline alert per entity is unresolved, even if the check runs twice at once
- [x] Acknowledging does not resolve it

## Comments

2026-12-24: Verified by HTTP tests and in Chrome with a real Traccar. Silence counts from the last position received, late ones included, or from when the present tracker was assigned if that is later. An entity that has never reported, or has no tracker, is not offline. Removing the tracker ends the alert. The alert starts at the moment the allowed silence was over.
