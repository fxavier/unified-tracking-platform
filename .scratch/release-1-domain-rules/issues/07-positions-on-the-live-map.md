# 07: Positions on the live map

**What to build:** A position forwarded by Traccar appears on the live map within seconds, for members who can access that entity. Follow the ingestion flow and field mapping of 1.2.0 §3.3. A development basemap is enough; the self-hosted extract is a separate task.

**Blocked by:** 06 (Members and entity access)

**Status:** ready-for-agent

**Spec:** `../PRD.md`

- [ ] A submitted position shows on the map with its age, speed, heading, and ignition and battery when supplied. Speed is converted from knots
- [ ] The map refreshes every 5 seconds, pauses when the tab is hidden and marks old positions as stale
- [ ] The same batch sent twice stores each position once
- [ ] An older position goes to history without moving the entity on the map
- [ ] Positions that are out of range, too old, in the future or without an assignment are quarantined with a reason
- [ ] An unknown tracker is counted and discarded without storing its coordinates
- [ ] Requests without Traccar's shared secret are refused, and no coordinates appear in the logs
