# 20: Delete expired data (TASK-081)

**What to build:** Every night, data older than each organization's retention period is deleted, without disturbing ingestion.

**Blocked by:** 09 (Trips and CSV exports); 11 (Crossing alerts with active hours)

**Status:** done

**Spec:** `specification-1.2.0.md` ADR-013; `../PRD.md`, "Suspension"

- [x] Positions, crossings and alerts older than the organization's retention period are gone, and so is the latest position when it is that old
- [x] One organization's period never affects another's data
- [x] Shortening the period takes effect on the next run
- [x] Quarantined positions are deleted after 14 days, whatever the organization's period
- [x] Audit records are deleted after 2 years. The application's normal database role still cannot delete them
- [x] An alert whose condition has not ended is kept until it ends
- [x] Records of erased periods are kept, so erased data still cannot return
- [x] Suspended organizations are included
- [x] Deletion runs in batches, continues after an interruption, and a failure in one organization does not stop the others
- [x] Each run records how many rows it deleted for each organization, and a missed run can be detected

## Comments

2026-12-24: Done. Each run is a row in `retention_run` with the rows deleted by kind. The job asks every hour whether last night's run is missing, so it makes up for downtime, and logs an error when an organization is more than 26 hours behind.
