# 18: Tracker status and support access

**What to build:** UTP's staff see when each tracker last reported, but not where. When an organization needs help, its administrator grants 24 hours of read-only access. See ADR-0020.

**Blocked by:** 08 (History with purpose and audit); 11 (Crossing alerts with active hours)

**Status:** done

**Spec:** `../PRD.md`, user stories 48-52

- [x] Without a grant, a platform administrator sees only the organization's name, status, member count, and each tracker's identifier and last report time
- [x] An organization administrator can grant access and end it early, and it expires after 24 hours
- [x] With a grant, staff can view the map, history and alerts, but cannot change or export anything
- [x] Viewing history under a grant requires a purpose
- [x] Every view is in the organization's own audit log under the staff member's name
- [x] Access is refused before a grant, after it expires and after it is ended

## Comments

2026-12-24: Done. Staff also see an organization's time zone, which they need to state the period of a privacy request. The map and lists refresh by themselves, so a look is recorded once every 10 minutes for as long as it lasts; history and trips are recorded every time. Checked in Chrome.
