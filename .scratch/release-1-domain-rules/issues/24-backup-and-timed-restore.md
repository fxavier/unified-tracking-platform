# 24: Backup and timed restore (TASK-061, TASK-062)

**What to build:** UTP can be restored after losing its database, within the agreed time, and without bringing back data that was erased.

**Blocked by:** 16 (Erase an entity's data for a period); 20 (Delete expired data); 23 (Staging environment)

**Status:** ready-for-agent

**Spec:** `specification-1.2.0.md` §5 (non-functional), §9 and ADR-013

- [ ] Backups are kept for 14 days with point-in-time recovery, and cover UTP, Keycloak and Traccar
- [ ] A restore into a separate instance loses at most 15 minutes and finishes within 4 hours. The measured time is recorded
- [ ] Erasures completed after the restored moment are applied again **before** anyone can sign in. The list needed for this survives the loss of the database and contains no coordinates
- [ ] The same is true for expired data, removed members and suspensions
- [ ] Positions missing since the restored moment are recovered from Traccar when Traccar still has them
- [ ] The steps are in `docs/runbooks/` and were followed by an agent or person who did not write them
- [ ] A failed or missing backup can be detected
- [ ] After a restore beside the old database, Terraform manages the restored one: the setting `database` names it, and `terraform/deploy.sh` and a new machine use it. Until then the script stops when the addresses differ (ticket 37), and `restore.md` forbids replacing the machine
- [ ] The restore test can be repeated monthly, and its temporary resources are removed afterwards
