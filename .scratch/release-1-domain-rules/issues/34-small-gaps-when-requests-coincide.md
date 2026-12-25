# 34: Small gaps when requests coincide or a tracker changes hands

Known and accepted for the pilot. They need requests that coincide, or arise around an erasure or a change of a tracker's assignment.

- Archiving an entity while a tracker is assigned to it, or while its assignment is given an end in the future, can leave the archived entity with an open assignment. Unassigning repairs it. Locking the entity in all three would prevent it.
- Changing a member's entity access while that member is removed can make one of the two requests fail with an error.
- After an erasure, an unusable position (such as one without a fix) dated after the end of the last assignment can stay in quarantine for up to 14 days.
- An erasure also deletes from Traccar what it received in the period with a wrong clock. Right after a tracker changes hands, that can be a position of the next owner. UTP keeps its own copy.
- For up to 5 minutes after a tracker changes organization, the trackers page shows it as unassigned, although its assignment is planned.
- An assignment that starts or ends in the past can make a silent tracker look as if it had just reported to UTP's staff.

**Blocked by:** None

**Status:** wontfix

## Comments

2026-12-24: Found in the last reviews of pull request #1.

2026-12-25: The owner decided on 2026-12-24 to accept these gaps for the pilot. Reopen this ticket after the pilot if one of them is seen in practice.
