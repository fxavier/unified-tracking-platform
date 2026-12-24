# 17: Suspend an organization

**What to build:** A platform administrator suspends an organization that has not paid. Its members lose access, recording continues for 30 days, and privacy requests can still be carried out.

**Blocked by:** 12 (Offline alerts); 15 (Alert emails); 16 (Erase an entity's data for a period)

**Status:** ready-for-agent

**Spec:** `../PRD.md`, user stories 43-47

- [ ] Members of a suspended organization are refused with a message that states the reason
- [ ] No alerts or emails are produced during suspension, nor afterwards for what happened during it
- [ ] Positions are recorded through day 30 and discarded without being stored from day 31
- [ ] Reactivation restores access at once, with the recorded history
- [ ] A platform administrator can run an export or erasure for the suspended organization without seeing its content, and it is audited
