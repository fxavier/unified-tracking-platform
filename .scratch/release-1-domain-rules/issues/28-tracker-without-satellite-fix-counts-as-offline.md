# 28: A tracker that reports without a satellite fix counts as offline

A tracker in a covered garage may keep reporting without knowing where it is. UTP then raises an offline alert after 2 or 24 hours, although `CONTEXT.md` defines Offline as a source that has been silent. Decide whether such a report ends the silence.

The pilot (02) shows how often real trackers do this.

**Blocked by:** None

**Status:** in-progress

**Decision (2026-12-24, owner):** A tracker that reports without a satellite fix is not offline, because it is still reporting. Such a report ends the silence and an existing offline condition, and prevents the offline alert.

## Acceptance criteria

- [ ] While a tracker reports without a fix, its entity raises no offline alert; once the reports stop, the alert comes after the allowed silence, counted from the last report
- [ ] Such a report ends an offline alert that is already there
- [ ] This holds for what Traccar 6.16 really forwards, where the old place and fix time come again and nothing marks them as old
- [ ] The same report delivered again, or read again by reconciliation, does not make a silent tracker look alive; a report that UTP missed counts from when Traccar received it
- [ ] The report counts for the entity that carries the tracker when it reports, even if the repeated place is from before the assignment, from another organization's time or erased. That place is not stored
- [ ] What is reported while recording is stopped by a suspension does not count
- [ ] UTP's staff see the time of the same last report
- [ ] The map keeps the age of the last known place, and says when the tracker has reported since without a new one

## Comments

2026-12-24: Found in the review of pull request #1.
