---
status: accepted
---

# What was removed is also written outside the database, and UTP repeats it before it opens on a restored one

A backup still contains what was erased, and the access that people had, up to the moment to which it is restored. UTP therefore keeps a list of removals outside the database. When UTP starts on a database that lacks entries of that list, it does them again before it accepts any request, runs any job or lets Traccar deliver anything.

**What an entry is.** The state of one thing after a change: identifiers and times only. A member's entry holds their role and which entities they may see; an organization's holds its suspensions and retention period. Only the last entry about each thing counts, so a member who was removed and came back stays, and a suspension that was lifted stays lifted. Entries exist for members and invitations, suspension and retention, support access that was ended, erasures, runs that deleted expired data, archived and deleted entities, revoked trackers, ended assignments and deleted geofences.

**How an entry is guaranteed.** It is a row in the table `removal`, stored in the transaction of the change itself. As soon as the transaction has committed, and before the request is answered, UTP writes the entry as a file of its own to `UTP_REMOVALS_DIR`. If UTP stops in between, or the disk is full, a job writes the missing files a minute later. In AWS the machine copies the directory to a bucket every minute; elsewhere the operator arranges a copy. The alarm `removals` goes off when writing or copying stops for ten minutes.

**How UTP knows.** A file is written only after its row was committed. So a file whose row is missing means that the database is older than the list. An ordinary restart never finds one, and nobody has to remember a switch. The rows are added when everything is done, so a failure half way leaves UTP closed, and the next start repeats all of it. If the database has rows but the directory is completely empty, the list itself is missing, and UTP does not start either.

## Considered Options

- **A command that the operator runs before starting UTP.** Someone under pressure can forget it, and then removed people are back in. Starting UTP is now the command.
- **One file to which lines are added.** Needs a lock, can end in half a line, and has to be uploaded whole every time. A file for each entry is complete or absent, and repeating the work writes nothing twice.
- **Writing the file before the commit.** Nothing could be lost, but a change that failed would be in the list and be done after a restore.
- **Sending each entry to AWS before answering.** Closes the gap below, but adds a dependency on AWS to every change, and to the containers permissions that they do not have now.
- **A second database.** Another service to run, back up and restore.
- **Recording events instead of states.** Restoring would have to replay them in order, additions included, and to know every kind of change ever made.

## Consequences

- **What can still be lost:** a change whose transaction committed when the database was lost, if UTP stopped in the milliseconds before the file was written; and the changes of the last minute if the machine and the database are lost together. In both cases the change comes undone and nobody is told.
- **What was added since the restored moment is lost**, as after any restore: new members, entities, trackers and assignments have to be made again. Someone who accepted an invitation since then finds it open again.
- UTP's list does not know what was changed directly in Keycloak: passwords, second factors, a disabled account, or who is a platform administrator. `restore.md` tells the operator to repeat those. When UTP finds removals to repeat, it also ends all sessions. When nothing was removed since the restored moment it cannot tell that the database was restored, so the operator always ends them in Keycloak: otherwise someone who signed out on a stolen device would be signed in again.
- Entries are kept for 21 days, because backups go back 14. A longer backup period needs a longer list: `Removals.KEPT`, and the bucket's rule in `storage.tf`. A file is deleted just before its row, because a file without a row is the sign of a restored database.
- A version of UTP from before this one writes no entries. What is removed while it runs, after going back to it, is not in the list.
- The clock decides which entry is the last. The machine's clock must not be set back. If it was, changes made meanwhile can lose against older ones.
- New code that removes data or withdraws access must record it. Nothing checks this automatically.
- A test environment must have a list of its own: with production's directory it would mix the two, and with production's backup it needs a copy of the list.
