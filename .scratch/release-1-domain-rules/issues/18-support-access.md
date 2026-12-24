# 18: Tracker status and support access

**What to build:** UTP's staff see when each tracker last reported, but not where. When an organization needs help, its administrator grants 24 hours of read-only access. See ADR-0020.

**Blocked by:** 08 (History with purpose and audit); 11 (Crossing alerts with active hours)

**Status:** ready-for-agent

**Spec:** `../PRD.md`, user stories 48-52

- [ ] Without a grant, a platform administrator sees only the organization's name, status, member count, and each tracker's identifier and last report time
- [ ] An organization administrator can grant access and end it early, and it expires after 24 hours
- [ ] With a grant, staff can view the map, history and alerts, but cannot change or export anything
- [ ] Viewing history under a grant requires a purpose
- [ ] Every view is in the organization's own audit log under the staff member's name
- [ ] Access is refused before a grant, after it expires and after it is ended
