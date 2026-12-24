# 32: Adding a person who already has an account

An administrator who adds the email address of someone from another organization sees the name that person has in Keycloak, and that person becomes a member without being asked. Decide whether they have to accept first.

**Blocked by:** None

**Status:** done

**Decision of the owner, 2026-12-24:** a person who already has an account must accept before becoming a member of another organization. Until then the administrator sees only what they typed, and must not learn from UTP's answer whether the email address already has an account. A person without an account keeps the present flow: an invitation by email, which they have to follow anyway.

**Design:** `docs/adr/0021-invitations.md`

- [x] A person who already has an account is no member until they accept: no access, no alert emails, not counted as an administrator
- [x] Until then the administrator sees the email and name they typed, and nothing from Keycloak
- [x] UTP answers the same for an address with and without an account: status, fields, errors, member list and audit log
- [x] The invited person gets an email in Portuguese whose link shows the invitation, which only they can accept or refuse
- [x] A person without an account sets a password from the email and becomes a member by opening the link in it, with no further question
- [x] Role, access to the whole fleet and access to single vehicles can be set and changed before acceptance, and apply from then on
- [x] A second factor is required of a future administrator only once they accept, unless the invitation created their account
- [x] The administrator sees who is still invited and until when, and can withdraw the invitation; it then cannot be accepted
- [x] Inviting the same person again sends the email again and keeps one invitation; a member cannot be invited
- [x] An invitation expires after 7 days, and what was typed is deleted with the organization's retention period
- [x] Creating an organization whose first administrator already has an account works the same way, and UTP's staff can invite another first administrator until one has accepted
- [x] When a step fails in the middle, or two requests coincide, nobody becomes a member without having accepted, and trying again works

## Comments

2026-12-24: Found in the review of pull request #1.

2026-12-24: Done. UTP keeps the invitation and sends the email itself; Keycloak's own invitations were tried on 26.8.4 and rejected (ADR-0021). No realm or production setting changes.

Tests, in the order of the criteria, in `InvitationTests` unless stated:

1. `someoneWithAnAccountIsNoMemberUntilTheyAccept`, `anInvitedPersonGetsNoAlertEmails`
2. `theAnswerDoesNotTellWhetherAnAddressHasAnAccount`, `someoneWhoWasRemovedHasToAcceptAgain`
3. `theAnswerDoesNotTellWhetherAnAddressHasAnAccount`, `refusalsAndFailuresDoNotTellEither`; `KeycloakTests.acceptsEveryNameThatUtpAccepts`
4. `someoneWithAnAccountIsAskedByEmail`, `anInvitationCanBeRefused`
5. `someoneWithoutAnAccountFollowsTheEmailThatSetsTheirPassword`, `anAccountThatNobodyHasUsedIsAskedByEachOrganization`, `onlyTheLinkThatSetThePasswordAnswersForSomeone`, `aNewPasswordLinkReplacesTheKeyWhichNobodyElseSees`; `KeycloakTests.sendsALinkInPortugueseThatSetsAPasswordAndEndsInTheWebApp`. That the web app sends the key from the link by itself has no automated test.
6. `whatWasChosenBeforeAcceptanceAppliesAfterIt`
7. `someoneWithAnAccountIsNoMemberUntilTheyAccept`, `someoneMadeAdministratorDuringTheirAcceptanceNeedsASecondFactorFirst`, `someoneWithoutAnAccountFollowsTheEmailThatSetsTheirPassword`
8. `anInvitationExpiresAndIsForgotten`, `aWithdrawnInvitationCannotBeAccepted`, `theLogNamesUtpsStaffOnlyOnceTheyHaveAccepted`
9. `invitingAgainSendsTheEmailAgainAndKeepsOneInvitation`, `invitingTwiceAtOnceKeepsOneInvitation`
10. `anInvitationExpiresAndIsForgotten`
11. `aFirstAdministratorWithAnAccountIsAskedToo`, `staffCanInviteAnotherFirstAdministratorUntilOneHasAccepted`, `anOrganizationWhoseAdministratorCannotBeAskedIsNotCreated`
12. `anAcceptanceThatFailsHalfwayCanBeRepeated`, `anInvitationWithdrawnDuringItsAcceptanceIsWithdrawn`, `acceptingTwiceAtOnceJoinsOnce`

Decisions: 7 days, also for the link that sets a password, which lasted 12 hours before. A person without an account is shown as invited until they open the link, because showing them as a member at once would tell that they had none. Names that Keycloak refuses are now refused with a 400 for everyone. An organization has no members until its first administrator accepts.

Limits: how long an answer takes may still tell whether an account exists. Nothing limits how often someone is invited. People who were added before this change stay members.

Full backend run on 2026-12-24: 185 tests, no failures. The web app builds.

2026-12-24: The independent review found two mistakes, both fixed after a failing test.

- Someone with an account could join without being asked: a flag on the invitation, not the link, decided it. Now only a random key in the email that sets the password does, and the server checks it (`onlyTheLinkThatSetThePasswordAnswersForSomeone`).
- A refusal by a person of UTP's staff stored their name. A record without an actor now has no staff name. An acceptance does keep it: they are a member from then on, whose name the administrators see anyway, and the organization should know that they work for UTP (`theLogNamesUtpsStaffOnlyOnceTheyHaveAccepted`).

People cannot change their own email or username in Keycloak with our realm file (`KeycloakTests.peopleCannotChangeTheirOwnEmail`), so nobody can take the address that someone else is invited by. Also tried by hand: a changed form at sign-in, and Keycloak's action for a new email, which is off.

Limits added: Keycloak logs the link with its key when someone mistypes the new password. Only the invited person can use it. An account made for an invitation stays in Keycloak after refusal, withdrawal or expiry.

Full backend run after these changes: 189 tests, no failures. The web app builds.

2026-12-24: The orchestrator tried the flows in a browser with the real Keycloak, the invitation and member pages also at 390 px: a new person joins from the password link without a question; someone with an account is asked, also when signed out or with a made-up key; refusal, which neither the list nor the log attributes to anyone; withdrawal; and staff inviting another first administrator, who is asked for a second factor.

Open, minor: if signing in fails after an invitation link was followed, "Tentar novamente" forgets the invitation, and the person has to open the email again.
