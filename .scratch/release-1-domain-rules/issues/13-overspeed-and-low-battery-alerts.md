# 13: Overspeed and low battery alerts

**What to build:** Members are alerted when an entity exceeds its speed limit or its battery is low. Both resolve by themselves.

**Needed from the user before starting:** the battery level that counts as low, the level at which the alert ends, and whether overspeed needs a minimum duration.

**Blocked by:** 12 (Offline alerts)

**Status:** needs-info

**Spec:** `../PRD.md`, user stories 18, 20

- [ ] The three open values are decided and recorded in this ticket
- [ ] Overspeed applies only to entities with a speed limit, and resolves when the speed drops back
- [ ] Low battery resolves when the battery recovers to the agreed level
- [ ] A value hovering around a threshold does not raise repeated alerts
- [ ] A late position neither raises nor resolves an alert
