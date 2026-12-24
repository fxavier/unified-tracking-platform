# 20: Delete expired data (TASK-081)

**What to build:** Every night, data older than each organization's retention period is deleted, without disturbing ingestion.

**Blocked by:** 09 (Trips and CSV exports); 11 (Crossing alerts with active hours)

**Status:** ready-for-agent

**Spec:** `specification-1.2.0.md` ADR-013; `../PRD.md`, "Suspension"

- [ ] Positions, crossings and alerts older than the organization's retention period are gone, and so is the latest position when it is that old
- [ ] One organization's period never affects another's data
- [ ] Shortening the period takes effect on the next run
- [ ] Quarantined positions are deleted after 14 days, whatever the organization's period
- [ ] Audit records are deleted after 2 years. The application's normal database role still cannot delete them
- [ ] An alert whose condition has not ended is kept until it ends
- [ ] Records of erased periods are kept, so erased data still cannot return
- [ ] Suspended organizations are included
- [ ] Deletion runs in batches, continues after an interruption, and a failure in one organization does not stop the others
- [ ] Each run records how many rows it deleted for each organization, and a missed run can be detected
