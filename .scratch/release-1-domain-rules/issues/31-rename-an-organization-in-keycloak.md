# 31: Rename an organization in Keycloak too

Renaming organization A to B changes only UTP. Keycloak keeps the name A, so creating a new organization called A is refused although UTP lists none.

**Blocked by:** None

**Status:** ready-for-agent

**Spec:** `specification-1.2.0.md` ADR-006

- [ ] Renaming an organization in UTP also renames it in Keycloak, and a new organization can then take the old name
- [ ] A name that another organization has is refused with a 409 that says so, and nothing changes: not the name on either side, nor the other settings in the same request
- [ ] When either side fails in the middle, both keep the old name, or the same rename succeeds when it is tried again
- [ ] Two renames of an organization at once leave the same name in UTP and Keycloak
- [ ] Changing only the time zone or retention does not call Keycloak, also when the unchanged name is sent along, as the web app does
- [ ] People who are signed in keep their access after a rename

## Comments

2026-12-24: Found in the review of pull request #1.
