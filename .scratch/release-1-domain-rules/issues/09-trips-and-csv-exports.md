# 09: Trips and CSV exports

**What to build:** A manager sees an entity's trips with distance for a period, and exports trips or position history as CSV. Trips are calculated on request and never stored.

**Blocked by:** 08 (History with purpose and audit)

**Status:** done

**Spec:** `../PRD.md`, user stories 8-11, 35

- [x] Trips follow the start and end rules of FR-007, and the thresholds can be changed by configuration
- [x] A late position changes a trip that was already shown
- [x] A report covers at most 31 days; a longer period gives a clear error
- [x] Distance uses the odometer when available and is otherwise labelled as an estimate
- [x] Viewing trips requires a purpose and is audited
- [x] Every export asks for a purpose again and is audited
- [x] Export links last 15 minutes and files are deleted after 24 hours

## Comments

2026-12-24: Verified by HTTP tests and in Chrome. Decisions taken while building: a pause of 5 minutes or more without positions ends a trip only if the entity barely moved during it, because parked trackers go silent; a trip cut by the start or end of the period is shown in part; exported history keeps the 7-day limit of the screen, trips 31 days. Export files are kept in the database instead of the S3 bucket of 1.2.0 §9: they are small, live a day at most, and are covered by row-level security and by erasure. CSV files use semicolons and decimal commas, which a spreadsheet set to Portuguese opens correctly.
