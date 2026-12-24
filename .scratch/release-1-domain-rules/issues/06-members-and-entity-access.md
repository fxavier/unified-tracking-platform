# 06: Members and entity access

**What to build:** An administrator adds members, gives each a role and limits some of them to chosen vehicles and assets.

**Blocked by:** 05 (Register vehicles, assets and trackers)

**Status:** ready-for-agent

**Spec:** `../PRD.md`

- [ ] The roles and permissions of 1.2.0 §7 are enforced on every endpoint that exists so far
- [ ] A member limited to some entities sees only those, in lists and by identifier
- [ ] Entity access can have an end date and stops working when it passes
- [ ] A removed member loses access on their next request
- [ ] Tests can move the clock instead of waiting
