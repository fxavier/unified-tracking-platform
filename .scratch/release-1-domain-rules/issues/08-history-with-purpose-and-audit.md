# 08: History with purpose and audit

**What to build:** A member chooses a purpose from the fixed list and views where an entity has been. An administrator sees in the audit log who looked, at what and why.

**Blocked by:** 07 (Positions on the live map)

**Status:** done

**Spec:** `../PRD.md`, user stories 7, 33, 34, 36, 37

- [x] History is shown on the map for up to 7 days per request; a longer period gives a clear error
- [x] The purpose is chosen once, stays visible, can be changed and is forgotten at sign-out
- [x] A request without a valid purpose is rejected
- [x] The audit log shows the member, entity, period and purpose, never coordinates or free text
- [x] A late position recorded before a tracker was moved appears under the entity that carried it then
- [x] Operators and Viewers cannot view history

## Comments

2026-12-24: Verified by HTTP tests and in Chrome. The purpose is kept in memory only, so it is also forgotten when the page is reloaded. While building this, server errors turned out to be reported as 403; they are now reported as 500.
