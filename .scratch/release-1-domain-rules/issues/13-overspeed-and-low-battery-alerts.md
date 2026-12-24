# 13: Overspeed and low battery alerts

**What to build:** Members are alerted when an entity exceeds its speed limit or its battery is low. Both resolve by themselves.

**Decided by the user on 2026-12-24:** low battery starts at 20% or below and ends at 30% or above. Overspeed starts after 2 consecutive positions above the limit and ends after 2 consecutive positions at or below it.

**Blocked by:** 12 (Offline alerts)

**Status:** done

**Spec:** `../PRD.md`, user stories 18, 20

- [x] The three open values are decided and recorded in this ticket
- [x] Overspeed applies only to entities with a speed limit, and resolves when the speed drops back
- [x] Low battery resolves when the battery recovers to the agreed level
- [x] A value hovering around a threshold does not raise repeated alerts
- [x] A late position neither raises nor resolves an alert

## Comments

2026-12-24: Verified by HTTP tests and in Chrome with a real Traccar. A speed equal to the limit is not above it. Both alerts carry the time of the first position that showed the change. Removing the speed limit ends an overspeed alert.
