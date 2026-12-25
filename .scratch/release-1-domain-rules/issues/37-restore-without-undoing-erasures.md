# 37: A restore does not bring back what was removed

**What to build:** After UTP's database is restored to an earlier moment, everything that was removed since then is removed again before anyone can sign in. Ticket 24 then times a real restore in staging.

**Blocked by:** 16 (Erase an entity's data for a period); 20 (Delete expired data)

**Status:** ready-for-agent

**Spec:** `specification-1.2.0.md` §5 (non-functional), §9 and ADR-013

- [ ] Erasures, removed members, withdrawn access and suspensions are recorded in a list that survives the loss of the database. It holds identifiers and periods only: no coordinates, names or email addresses
- [ ] An entry cannot be lost when UTP stops between the change and its recording
- [ ] After a restore, one command applies the list again and deletes expired data, and only then does UTP answer people. Until that is done, nobody can sign in to UTP, also after a restart
- [ ] Applying it twice changes nothing more, and a failure half way can be repeated
- [ ] An entry about something that does not exist in the restored database does not stop the rest
- [ ] Tested by really dumping and restoring a database locally: back up, remove, restore, run the command, and nothing removed is visible. UTP, Keycloak and Traccar are all covered
- [ ] Positions that Traccar still has are recovered afterwards, except erased ones
- [ ] Entries are deleted once no backup can need them (14 days, with a margin)
- [ ] The steps are in `docs/runbooks/`, and someone who did not write them has followed them locally
