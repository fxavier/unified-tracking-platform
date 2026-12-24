# 10: Geofences and crossings

**What to build:** A manager draws a circle or polygon, links vehicles and assets to it, and sees a record of each confirmed crossing. Nothing raises an alert yet.

**Blocked by:** 07 (Positions on the live map)

**Status:** done

**Spec:** `../PRD.md`, user stories 12, 17

- [x] Geofences can be drawn, edited, deactivated and deleted on the map
- [x] A crossing is recorded after 2 consecutive positions on the new side; positions with accuracy worse than 100 m are ignored
- [x] The first evaluation sets the state without recording a crossing
- [x] A late position neither changes the state nor records a crossing
- [x] The same batch sent twice records each crossing once
- [x] Members see crossings only for entities they can access

## Comments

2026-12-24: Verified by HTTP tests and in Chrome, drawing on the map and crossing with positions sent through Traccar. A crossing carries the time of the first of the two positions on the new side. Changing the shape or pausing a geofence starts again silently. A limited member sees and changes only the links to entities they can access. The map can be drawn on without a mouse.
