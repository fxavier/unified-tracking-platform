# 07: Positions on the live map

**What to build:** A position forwarded by Traccar appears on the live map within seconds, for members who can access that entity. Follow the ingestion flow and field mapping of 1.2.0 §3.3. A development basemap is enough; the self-hosted extract is a separate task.

**Blocked by:** 06 (Members and entity access)

**Status:** done

**Spec:** `../PRD.md`

- [x] A submitted position shows on the map with its age, speed, heading, and ignition and battery when supplied. Speed is converted from knots
- [x] The map refreshes every 5 seconds, pauses when the tab is hidden and marks old positions as stale
- [x] The same batch sent twice stores each position once
- [x] An older position goes to history without moving the entity on the map
- [x] Positions that are out of range, too old, in the future or without an assignment are quarantined with a reason
- [x] An unknown tracker is counted and discarded without storing its coordinates
- [x] Requests without Traccar's shared secret are refused, and no coordinates appear in the logs

## Comments

2026-12-24: Verified by HTTP tests, with a payload captured from Traccar 6.16, and in Chrome with a real Traccar: new positions appear within 5 seconds. Three findings: Traccar forwards position id 0, so UTP derives its own event id from the content; the 'since' parameter of 1.2.0 §7 was left out because one organization's entities fit in one small response; and Traccar's forward retries crash once a tracker has disconnected, so positions sent while UTP is down are recovered only by reconciliation (built with ticket 16).

2026-12-24: The gap above is closed. Reconciliation (TASK-074) reads Traccar's copy every 10 minutes. With a real Traccar, 5 positions sent while the backend was stopped arrived 30 seconds after it was back. Trackers registered in UTP are now also registered in Traccar.
