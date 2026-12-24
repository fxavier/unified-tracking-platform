# 28: A tracker that reports without a satellite fix counts as offline

A tracker in a covered garage may keep reporting without knowing where it is. UTP then raises an offline alert after 2 or 24 hours, although `CONTEXT.md` defines Offline as a source that has been silent. Decide whether such a report ends the silence.

The pilot (02) shows how often real trackers do this.

**Blocked by:** None

**Status:** needs-triage

## Comments

2026-12-24: Found in the review of pull request #1.
