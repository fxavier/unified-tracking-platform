# 08: History with purpose and audit

**What to build:** A member chooses a purpose from the fixed list and views where an entity has been. An administrator sees in the audit log who looked, at what and why.

**Blocked by:** 07 (Positions on the live map)

**Status:** ready-for-agent

**Spec:** `../PRD.md`, user stories 7, 33, 34, 36, 37

- [ ] History is shown on the map for up to 7 days per request; a longer period gives a clear error
- [ ] The purpose is chosen once, stays visible, can be changed and is forgotten at sign-out
- [ ] A request without a valid purpose is rejected
- [ ] The audit log shows the member, entity, period and purpose, never coordinates or free text
- [ ] A late position recorded before a tracker was moved appears under the entity that carried it then
- [ ] Operators and Viewers cannot view history
