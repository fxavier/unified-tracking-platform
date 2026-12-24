# 31: Rename an organization in Keycloak too

Renaming organization A to B changes only UTP. Keycloak keeps the name A, so creating a new organization called A is refused although UTP lists none.

**Blocked by:** None

**Status:** done

**Spec:** `specification-1.2.0.md` ADR-006

- [x] Renaming an organization in UTP also renames it in Keycloak, and a new organization can then take the old name
- [x] A name that another organization has is refused with a 409 that says so, and nothing changes: not the name on either side, nor the other settings in the same request
- [x] When either side fails in the middle, both keep the old name, or the same rename succeeds when it is tried again
- [x] Two renames of an organization at once leave the same name in UTP and Keycloak
- [x] Changing only the time zone or retention does not call Keycloak, also when the unchanged name is sent along, as the web app does
- [x] People who are signed in keep their access after a rename

## Comments

2026-12-24: Found in the review of pull request #1.

2026-12-24: Done. Keycloak is renamed first, because only it knows whether the name is free, and is renamed back when UTP cannot store the name. If that fails too, UTP still has the old name and trying the same rename again repairs Keycloak. Only the name changes there: Keycloak refuses another alias, which is the key of the claim in tokens. A blank name is now refused with a 400.

Tests, in the order of the criteria, in `OrganizationTests` unless stated:

1. `renamingAnOrganizationFreesItsOldName`; `KeycloakTests.renamesAnOrganizationAndFreesItsName`
2. `aNameThatAnotherOrganizationHasIsRefusedAndNothingChanges`; `KeycloakTests.refusesANameThatAnotherOrganizationHas`
3. `aRenameThatUtpCannotStoreIsUndoneInKeycloak`, `aRenameWhoseAnswerWasLostSucceedsWhenItIsTriedAgain`
4. `twoRenamesAtOnceLeaveTheSameNameOnBothSides`, `savingOtherSettingsDoesNotUndoARename`
5. `otherSettingsAreSavedWhileKeycloakIsDown`
6. `renamingAnOrganizationFreesItsOldName` uses the token from before the rename; `KeycloakTests.renamesAnOrganizationAndFreesItsName` proves that the identifier, alias and members stay

Limit: the lock that puts renames in order works within one backend process. An organization renamed before this change keeps its old name in Keycloak until it is renamed again.
