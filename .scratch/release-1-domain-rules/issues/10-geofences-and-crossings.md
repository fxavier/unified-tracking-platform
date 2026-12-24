# 10: Geofences and crossings

**What to build:** A manager draws a circle or polygon, links vehicles and assets to it, and sees a record of each confirmed crossing. Nothing raises an alert yet.

**Blocked by:** 07 (Positions on the live map)

**Status:** ready-for-agent

**Spec:** `../PRD.md`, user stories 12, 17

- [ ] Geofences can be drawn, edited, deactivated and deleted on the map
- [ ] A crossing is recorded after 2 consecutive positions on the new side; positions with accuracy worse than 100 m are ignored
- [ ] The first evaluation sets the state without recording a crossing
- [ ] A late position neither changes the state nor records a crossing
- [ ] The same batch sent twice records each crossing once
- [ ] Members see crossings only for entities they can access
