# 17: Suspend an organization

**What to build:** A platform administrator suspends an organization that has not paid. Its members lose access, recording continues for 30 days, and privacy requests can still be carried out.

**Blocked by:** 12 (Offline alerts); 15 (Alert emails); 16 (Erase an entity's data for a period)

**Status:** done

**Spec:** `../PRD.md`, user stories 43-47

- [x] Members of a suspended organization are refused with a message that states the reason
- [x] No alerts or emails are produced during suspension, nor afterwards for what happened during it
- [x] Positions are recorded through day 30 and discarded without being stored from day 31
- [x] Reactivation restores access at once, with the recorded history
- [x] A platform administrator can run an export or erasure for the suspended organization without seeing its content, and it is audited

## Comments

2026-12-24: Done. Positions recorded after day 30 are also refused after reactivation, when trackers or Traccar may still deliver them. An export goes by email to the organization's administrators, with a link that works for 24 hours. Checked in Chrome.
