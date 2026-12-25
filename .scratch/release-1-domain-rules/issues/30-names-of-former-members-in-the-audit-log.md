# 30: Names of former members in the audit log

The audit log shows a person who has left the organization only by identifier, so an administrator cannot tell which former employee looked at a driver's history (user story 36). Decide whether the name should stay visible, and for how long.

**Blocked by:** None

**Status:** done

**Decision of the owner, 2026-12-24:** the names of former members stay visible in the audit log for as long as the log entry is kept.

- [x] After a member is removed, each entry about what they did still shows their name, also when their account in Keycloak is gone
- [x] An entry keeps the name the person had when it was made; a later name of someone who has left is never shown
- [x] Someone removed and invited again shows no new name until they accept; a refusal or withdrawal shows none
- [x] UTP's staff stay marked as staff, a member who also works for UTP counts as a member, and an entry without a person has no name
- [x] Any name that Keycloak accepts can be recorded, so a long name never stops anyone from working
- [x] The token that Keycloak gives the web app carries the name
- [x] The name is deleted together with its entry after 2 years, and only the organization's administrators see it
- [x] The audit page shows the name in Portuguese, and says so when the name is not known

## Comments

2026-12-24: Found in the review of pull request #1.

2026-12-24: Done. Each audit record now holds the name of the member who did it (`audit_event.member_name`, migration V20), taken from their sign-in token as is already done for UTP's staff.

Tests, in the order of the criteria:

1. `MemberTests.aFormerMemberKeepsTheirNameInTheAuditLog`
2. and 3. `InvitationTests.theLogShowsNoNewNameOfSomeoneWhoWasRemovedUntilTheyAcceptAgain`
4. `MemberTests.aFormerMemberKeepsTheirNameInTheAuditLog`, `MemberTests.aMemberWhoAlsoWorksForUtpIsNamedAsAMember`, `InvitationTests.theLogNamesUtpsStaffOnlyOnceTheyHaveAccepted`
5. `MemberTests.theLongestNameStopsNobody`, and for UTP's staff `SupportAccessTests.theLongestNameStopsNoStaff`
6. `KeycloakTests.theWebAppsTokenCarriesThePersonsName`, which signs in to the real Keycloak as the web app does
7. The name is a column of the record: `RetentionTests.auditRecordsGoAfterTwoYearsAndTheApplicationCannotDeleteOthers`, `MemberTests.eachRoleCanDoOnlyWhatItAllows`, `SupportAccessTests.aGrantLastsADayAndAllowsLookingOnly`, `TenantIsolationTests`
8. No automated test: the web app has none. Checked in a browser, see below.

Why a name in each record, and not one stored on removal: it needs no answer from Keycloak when someone is removed, and it still works when the account was deleted first. The name goes with its record, without a second thing to expire. No later name can appear. The price is that the name is repeated.

Decisions:

- The page shows a current member under the name they have now, as before, and a former member under the name in each record. Someone who changed their name before leaving therefore appears under both.
- If the member list cannot be loaded, or a member's account is gone from Keycloak, the page also uses the name in the record.
- Beside the name of anyone not in the member list, UTP's staff included, the page shows the first 8 characters of their identifier, which open to the whole one by touch or keyboard. People can change their own name in Keycloak, so a former member could otherwise appear only as a colleague.

Limits:

- Records from before this change have no name. Those of current members show it through the member list; those of someone who has left show "Nome desconhecido" with the identifier. They are not filled in, because UTP has not run in production.
- The name is the one in Keycloak, which people can change themselves.

Full backend run on 2026-12-24: 216 tests, no failures. A first full run had one failure, `CrossingAlertTests.acknowledgingShowsWhoAndWhenAndNothingElse`: test tokens now carry the person's own name, and that test still expected the old fixed one. The web app builds.

2026-12-24: The independent review found four minor points, all fixed.

- The recorded name hid the identifier of someone who has left; see the decisions.
- `staff_name` held 200 characters, so a longer name of UTP's staff made the action fail. V20 now makes it `TEXT` too. No view or function uses the column, and the previous version reads and writes it as before.
- The page said "Nome desconhecido" of current members while the member list loaded, or when it failed. It now says so only once the list is there, and shows the error if it fails.
- An outdated comment in `TenantFilter`.

The full run above was before `main` and ticket 33 were merged in and before these fixes. After them ran `SupportAccessTests`, `MemberTests`, `InvitationTests`, `SuspensionTests`, `RetentionTests`, `CrossingAlertTests`, `TenantIsolationTests` and `ModularityTests`: 80 tests, no failures. The web app builds; the page was not seen in a browser. The full run is left to CI.

2026-12-25: The orchestrator checked the audit page in a browser with the real Keycloak, also at 390 px: a person who joined and was removed keeps their name, the identifier opens with the keyboard, an older entry of someone who left shows "Nome desconhecido", and a member list that fails shows an error.
