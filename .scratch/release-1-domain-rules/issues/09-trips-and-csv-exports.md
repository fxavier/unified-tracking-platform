# 09: Trips and CSV exports

**What to build:** A manager sees an entity's trips with distance for a period, and exports trips or position history as CSV. Trips are calculated on request and never stored.

**Blocked by:** 08 (History with purpose and audit)

**Status:** ready-for-agent

**Spec:** `../PRD.md`, user stories 8-11, 35

- [ ] Trips follow the start and end rules of FR-007, and the thresholds can be changed by configuration
- [ ] A late position changes a trip that was already shown
- [ ] A report covers at most 31 days; a longer period gives a clear error
- [ ] Distance uses the odometer when available and is otherwise labelled as an estimate
- [ ] Viewing trips requires a purpose and is audited
- [ ] Every export asks for a purpose again and is audited
- [ ] Export links last 15 minutes and files are deleted after 24 hours
