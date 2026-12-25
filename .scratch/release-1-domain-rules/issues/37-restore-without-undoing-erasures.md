# 37: A restore does not bring back what was removed

**What to build:** After UTP's database is restored to an earlier moment, everything that was removed since then is removed again before anyone can sign in. Ticket 24 then times a real restore in staging.

**Blocked by:** 16 (Erase an entity's data for a period); 20 (Delete expired data)

**Status:** done

**Spec:** `specification-1.2.0.md` §5 (non-functional), §9 and ADR-013

- [x] Erasures, removed members, withdrawn access and suspensions are recorded in a list that survives the loss of the database. It holds identifiers and periods only: no coordinates, names or email addresses. `RestoreTests.whoLostAccessDoesNotGetItBack`, `theLastStateOfASuspensionCounts`, `theListSaysNothingPersonalAndForgetsAfterThreeWeeks`
- [x] An entry cannot be lost when UTP stops between the change and its recording. `whatUtpDidNotManageToWriteIsWrittenLater`. One gap remains, see below
- [x] After a restore, one command applies the list again and deletes expired data, and only then does UTP answer people. Until that is done, nobody can sign in to UTP, also after a restart. `utpStaysClosedUntilEverythingIsDoneAndDoesItOnce`, and `run.sh` with the real Keycloak
- [x] Applying it twice changes nothing more, and a failure half way can be repeated. The same test
- [x] An entry about something that does not exist in the restored database does not stop the rest. `theLastStateOfASuspensionCounts`, with an organization that the backup does not have
- [x] Tested by really dumping and restoring a database locally: back up, remove, restore, run the command, and nothing removed is visible. UTP, Keycloak and Traccar are all covered. The rehearsal below; `RestoreTests` for UTP's database; and a new step in `infrastructure/production/test/run.sh` for all three
- [x] Positions that Traccar still has are recovered afterwards, except erased ones. `erasedAndExpiredDataStaysAwayAndTheRestIsRecoveredFromTraccar`, and `run.sh`
- [x] Entries are deleted once no backup can need them (14 days, with a margin). 21 days: `theListSaysNothingPersonalAndForgetsAfterThreeWeeks`; 30 in the bucket: `terraform test`
- [x] The steps are in `docs/runbooks/`, and someone who did not write them has followed them locally. On 2026-12-25, see below

## Comments

**2026-12-25.** Built as in ADR-0022. The list has a row for each entry, stored with the change itself, and a file for each entry outside the database. UTP finds files without rows when it starts on an older database, and removes everything again before it answers anybody. The one command is therefore `deploy.sh`, and nobody can forget it.

What can still be lost, or has to be done by hand:

- a change that was committed just before the database was lost, if UTP stopped in the milliseconds before it wrote the file;
- the changes of the last minute, if the machine and the database are lost together;
- what was changed directly in Keycloak (passwords, second factors, disabled accounts, platform administrators);
- what people added after the restored moment, and the positions that Traccar received since then, because its database goes back too;
- what an older version of UTP removes after going back to it. Nothing checks that new code records what it removes; `CLAUDE.md` asks for it.

While UTP is closed it does not report, so the alarms `health` and `silence` go off. A new alarm, `removals`, says when the list is no longer written or copied.

Checked: all backend tests, `terraform test`, and `run.sh` with its new step, which passed in CI.

The rehearsal in `docs/runbooks/restore.md` was followed once by its author, in a browser, on volumes of its own. That found a fault in the code and a wrong step, both corrected. Its step 6 replaces the development databases and Traccar's data, and step 11 drops the old ones, so use other volumes if those matter.

After the review: a setting that is saved while a suspension is being stored no longer records the organization as active; an entry that arrives late no longer undoes a newer change; and when nothing was removed since the restored moment UTP cannot tell that it was restored, so the operator always ends the sessions in Keycloak. On AWS, `terraform/deploy.sh` stops after a restore instead of going back to the old database. Ticket 24 has to make Terraform manage the restored one.

**2026-12-25, the rehearsal.** A separate agent that did not write the steps followed "By hand, on your own computer" on commit `c080cf6`, steps 1 to 11 as written, in a real browser. It used separate volumes (`r37_*`), so the volume name in steps 4 and 6 differed. It passed: nothing that was removed came back, neither data nor access. Steps 6 to 8 took 57 seconds, on an almost empty database. Its remarks are in the runbook. Not covered: the production procedure, the SQL for a new administrator by hand, and AWS (ticket 24).
