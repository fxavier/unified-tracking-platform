# 28: A tracker that reports without a satellite fix counts as offline

A tracker in a covered garage may keep reporting without knowing where it is. UTP then raises an offline alert after 2 or 24 hours, although `CONTEXT.md` defines Offline as a source that has been silent. Decide whether such a report ends the silence.

The pilot (02) shows how often real trackers do this.

**Blocked by:** None

**Status:** done

**Decision (2026-12-24, owner):** A tracker that reports without a satellite fix is not offline, because it is still reporting. Such a report ends the silence and an existing offline condition, and prevents the offline alert.

## Acceptance criteria

- [x] While a tracker reports without a fix, its entity raises no offline alert; once the reports stop, the alert comes after the allowed silence, counted from the last report (`ConditionAlertTests.aTrackerThatReportsWithoutAFixIsNotOffline`)
- [x] Such a report ends an offline alert that is already there (the same test)
- [x] This holds for what Traccar 6.16 really forwards, where the old place and fix time come again and nothing marks them as old (`TraccarTests.aTrackerWithoutASatelliteFixRepeatsTheOldPlaceUnderANewServerTime`)
- [x] The same report delivered again, or read again by reconciliation, does not make a silent tracker look alive; a report that UTP missed counts from when Traccar received it (`ReconciliationTests.readingAPositionAgainDoesNotMakeATrackerLookAlive`, `aMissedReportCountsFromWhenTraccarReceivedIt`, `ConditionAlertTests.aReportThatWasDelayedOnItsWayEndsTheAlertIfItWasInTime`)
- [x] The report counts for the entity that carries the tracker when it reports, even if the repeated place is from before the assignment, from another organization's time or erased. A place of the last two kinds is not stored (`ConditionAlertTests.aReportWithoutAFixCountsForWhateverCarriesTheTrackerNow`, `ReconciliationTests.aPlaceFromThePreviousOwnerIsNotStoredButShowsThatTheTrackerReports`, `ErasureTests.aTrackerThatRepeatsAnErasedPlaceIsNotOffline`)
- [x] What is reported while recording is stopped by a suspension does not count (`SuspensionTests.whatIsReportedWhileRecordingIsStoppedDoesNotCountAsAReport`)
- [x] UTP's staff see the time of the same last report (`ReconciliationTests.aMissedReportCountsFromWhenTraccarReceivedIt`, `SuspensionTests` as above)
- [x] The map keeps the age of the last known place, and says when the tracker last reported if that was clearly later (the API in `aTrackerThatReportsWithoutAFixIsNotOffline`; the screen was checked in a browser during review)

## Comments

2026-12-24: Found in the review of pull request #1.

2026-12-24: Done. What Traccar 6.16 does was captured from a real one: a report without a location goes out with the last known place and fix time, `valid` as it was then, and no mark that it is old. Only the server time is new, and it is the same when Traccar tries again and when it is read through the API. So UTP now measures silence by that time and not by which positions were new to it.

Decisions: every report counts, also one that UTP cannot use for another reason (a wrong clock, impossible values), because it cannot be told apart from a tracker without a fix and UTP's staff already saw it as reporting. Reports count from when Traccar received them, not from when UTP did. They count only for the entity that carries the tracker at that moment; a late position no longer ends the silence of a vehicle that has another tracker by now.

Limits:
- The ignition and battery in a report without a fix are not used. A vehicle whose last known place had the ignition on is still offline after 2 hours of silence, although it was switched off in the garage.
- An entity that has never had a place, or whose latest one was erased, has no offline alert, as before.
- A report without a new place that Traccar failed to forward is found only by the reconciliation that reads everything, once a day or after an outage, unless the old place is recent. Even that one asks only for places of the last 14 days, so a missed report that repeats an older place is never found. The next report ends the alert anyway.

2026-12-24: The orchestrator checked the map in a browser, also at 390 px, with a real local Traccar: the place kept its age, the report was shown and no extra position was stored. The findings of the independent review are fixed:
- The map now says "Última comunicação: há …", because a tracker that delivers a delayed place does have a new one. This wording was not seen in a browser again.
- A report that arrives late ends an offline alert by the same rule that raises one, with the present ignition, assignment and reactivation. Tests: `ConditionAlertTests.delayedReportsThatArriveOneByOneEndTheAlertOnceTheSilenceIsShortEnough`, `aDelayedReportThatTheIgnitionIsOffAllowsTheLongerSilence`, `aMissedReportDoesNotRaiseASecondAlertWhenTheSilenceCountsFromTheAssignment`.
