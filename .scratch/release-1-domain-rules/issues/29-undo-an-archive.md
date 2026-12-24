# 29: Undo archiving an entity

An archived vehicle cannot be brought back, and its plate cannot be registered again while it exists. After archiving by mistake, the only way out in the web app is to erase its history and delete it.

**Decision (owner, 2026-12-24):** an archived vehicle or asset can be brought back. Its plate stays reserved while the archived entity exists, as before.

**Blocked by:** None

**Status:** done

- [x] Whoever may archive an entity can bring it back, with its name, plate, settings and history as they were; it is audited, and the audit page names it
- [x] Another organization, a member without access to the entity, a role that may not archive, and support access cannot
- [x] The plate of an archived vehicle cannot be registered again
- [x] It comes back without a tracker, also when the archive had left an assignment open, and a tracker can be assigned to it again
- [x] Bringing back an entity that is in use, or doing it twice, changes nothing: its tracker stays and nothing more is audited
- [x] Archiving, bringing back and deleting the same entity at once run one after the other; one that was deleted meanwhile is not found
- [x] Bringing it back raises no alert by itself: not for the silence while it was archived, nor because of what its previous tracker had last reported about speed, battery or geofences. Conditions left open end
- [x] The fleet page offers it next to archived entities, in Portuguese, and says that a tracker has to be assigned again

## Comments

2026-12-24: Found in the review of pull request #1.

2026-12-24: Done. `POST /entities/{id}/unarchive`, with the permission of archiving.

Tests, in the order of the criteria:

1. `FleetTests.anArchivedVehicleComesBackAsItWasButWithoutItsTracker`; the label is in `AuditPage.tsx`
2. `FleetTests.otherOrganizationsDataLooksMissingAndTheAttemptIsAudited`, `MemberTests.aLimitedManagerCannotChangeWhatTheyCannotSee`, `MemberTests.eachRoleCanDoOnlyWhatItAllows`, `SupportAccessTests.aGrantLastsADayAndAllowsLookingOnly`, `EndpointSecurityTests`
3. `FleetTests.anArchivedVehicleComesBackAsItWasButWithoutItsTracker`
4. The same, and `FleetTests.aTrackerLeftOnAnArchivedEntityIsTakenOffWhenItComesBack`
5. `FleetTests.bringingBackAnEntityInUseOrTwiceChangesNothing`, `FleetTests.ofTwoWhoBringBackAnEntityAtOnceTheSecondLeavesItsNewTracker`
6. `FleetTests.archivingWaitsForBringingBackAndWins`, `FleetTests.anEntityDeletedMeanwhileCannotBeBroughtBack`, `ErasureTests.deletingAndBringingBackAtOnceDoNotWaitForEachOther`
7. `ConditionAlertTests.bringingAnEntityBackEndsWhatItsPreviousTrackerLeftOpenAndRaisesNothing`, `ConditionAlertTests.anOfflineAlertHasEndedWhenTheEntityIsBackBeforeTheNextCheck`, `CrossingAlertTests.whereAnEntityWasBeforeItWasArchivedRaisesNoCrossingWhenItIsBack`
8. Tried in a browser on 2026-12-24, also at phone width: archived, brought back, and a tracker assigned again. No automatic test, because the web app has none

Decisions:

- Archiving never removed an entity from its geofences, so they watch it again once it has a tracker. The page says so. The first new position after it comes back only shows where it stands.
- Archiving does not end an open speed or battery alert. Bringing the entity back does, with that moment as its end.
- Asking for an entity that is in use succeeds and does nothing, as the result is what was asked for.

Limit: assigning a tracker at the very moment of archiving can still leave it on the archived entity (ticket 34). Bringing the entity back takes it off.

Limit: positions that the old tracker recorded before the archive, but after the latest known one, can still arrive after the entity is back. They count as new, so they can raise a low battery alert, for example, or set where the entity stands for its geofences. This is unlikely, what they report is real, and any change of tracker already behaves this way.
