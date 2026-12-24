# 06: Members and entity access

**What to build:** An administrator adds members, gives each a role and limits some of them to chosen vehicles and assets.

**Blocked by:** 05 (Register vehicles, assets and trackers)

**Status:** done

**Spec:** `../PRD.md`

- [x] The roles and permissions of 1.2.0 §7 are enforced on every endpoint that exists so far
- [x] A member limited to some entities sees only those, in lists and by identifier
- [x] Entity access can have an end date and stops working when it passes
- [x] A removed member loses access on their next request
- [x] Tests can move the clock instead of waiting

## Comments

2026-12-24: Verified by HTTP tests and in Chrome: a viewer limited to one vehicle sees only that vehicle. Every endpoint must state its permission, enforced by a test.
