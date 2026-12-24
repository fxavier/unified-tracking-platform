# 30: Names of former members in the audit log

The audit log shows a person who has left the organization only by identifier, so an administrator cannot tell which former employee looked at a driver's history (user story 36). Decide whether the name should stay visible, and for how long.

**Blocked by:** None

**Status:** in-progress

**Decision of the owner, 2026-12-24:** the names of former members stay visible in the audit log for as long as the log entry is kept.

- [ ] After a member is removed, each entry about what they did still shows their name, also when their account in Keycloak is gone
- [ ] An entry keeps the name the person had when it was made; a later name of someone who has left is never shown
- [ ] Someone removed and invited again shows no new name until they accept; a refusal or withdrawal shows none
- [ ] UTP's staff stay marked as staff, a member who also works for UTP counts as a member, and an entry without a person has no name
- [ ] Any name that Keycloak accepts can be recorded, so a long name never stops anyone from working
- [ ] The token that Keycloak gives the web app carries the name
- [ ] The name is deleted together with its entry after 2 years, and only the organization's administrators see it
- [ ] The audit page shows the name in Portuguese, and says so when the name is not known

## Comments

2026-12-24: Found in the review of pull request #1.
