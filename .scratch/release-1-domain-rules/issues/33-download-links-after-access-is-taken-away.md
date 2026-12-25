# 33: Download links after access is taken away

A download link works for whoever holds it until it expires: 15 minutes, or 24 hours for a privacy export sent by email. That is also so when the person who made it has lost access in the meantime.

**Blocked by:** None

**Status:** done

**Decision (owner, 2026-12-24):** a download link stops working at once when the person who made the export loses access.

- [x] A link stops working when its maker is removed, gets a role that cannot export, or can no longer see the entity: removed from their list, expired, or changed from all entities to some
- [x] A link to an ordinary export does not work while the organization is suspended
- [x] A change that leaves the maker able to make the same export does not break the link, and neither does what happens to other members. When access is given back before the link expires, the link works again
- [x] Each administrator gets their own link to a privacy export. It works without signing in, during the suspension and after it, until 24 hours have passed or that person is no longer an administrator
- [x] Every link that opens nothing gives the same answer, a page in Portuguese that says neither why nor whether the export ever existed
- [x] A file from before this change, whose maker is unknown, cannot be downloaded

## Comments

2026-12-24: Found in the review of pull request #1.

2026-12-24: Done. Access is checked each time a link is opened, with the checks that requests go through: `Organizations.member` (which the request filter now uses too), the permission `reports:export`, `EntityAccess` and the suspension. Migration V19 stores on each file whose access counts.

Tests, in the order of the criteria, in `DownloadTests`:

1. `aLinkStopsWorkingWhenItsMakerIsRemoved`, `aLinkWorksOnlyWhileItsMakersRoleMayExport`, `aLinkWorksOnlyWhileItsMakerSeesTheEntity`
2. `aLinkDoesNotWorkDuringASuspension`
3. `aLinkStopsWorkingWhenItsMakerIsRemoved` (the link of someone else), `aLinkWorksOnlyWhileItsMakersRoleMayExport`, `aLinkWorksOnlyWhileItsMakerSeesTheEntity`, `aLinkDoesNotWorkDuringASuspension`
4. `eachAdministratorHasTheirOwnLinkToAPrivacyExport`, `aPrivacyExportThatCannotReachEveryAdministratorIsNotKept`
5. `theAnswerIsTheSameWhetherTheExportExistsOrNot`
6. `aFileWithoutAKnownMakerOpensForNobody`

Decisions:

- UTP's staff make a privacy export but may not have it, so the access that counts is that of the administrator who receives it. One shared link could not end for one of them only, so each gets an email with their own. A former administrator loses the link even if they stay a member, because these exports go to administrators only.
- If one of the emails cannot be sent, nothing is kept, as before. Links that already went out open nothing, and trying again sends new ones to all.
- Who made an older file is not recorded, so those links stop when this version is deployed: at most 15 minutes, or 24 hours for a privacy export, which staff can make again.

Limits: a file that was already downloaded stays with whoever has it. An account that is only disabled in Keycloak keeps its links until they expire, because UTP looks at the membership. If the previous version is put back, it checks only the time.

The emails of a privacy export go out one by one while the entity is locked, so a slow mail server holds up that entity's new positions for as long as all of them take. A link that arrives before the last email is sent works only once all are. One address that is always refused blocks the export for all administrators, as before.

2026-12-24: After review, a link whose organization is not a valid identifier gives the same page as any other that opens nothing, instead of an error that quotes it. Added to `theAnswerIsTheSameWhetherTheExportExistsOrNot`.

2026-12-24: The orchestrator tried it in a browser, together with ticket 32: an export was made and downloaded, the page stayed open, and a link whose maker no longer has access opened the refusal page, also at 390 px.
