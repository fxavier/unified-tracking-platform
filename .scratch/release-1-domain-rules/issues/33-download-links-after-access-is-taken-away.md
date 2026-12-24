# 33: Download links after access is taken away

A download link works for whoever holds it until it expires: 15 minutes, or 24 hours for a privacy export sent by email. That is also so when the person who made it has lost access in the meantime.

**Blocked by:** None

**Status:** in-progress

**Decision (owner, 2026-12-24):** a download link stops working at once when the person who made the export loses access.

- [ ] A link stops working when its maker is removed, gets a role that cannot export, or can no longer see the entity: removed from their list, expired, or changed from all entities to some
- [ ] A link to an ordinary export does not work while the organization is suspended
- [ ] A change that leaves the maker able to make the same export does not break the link, and neither does what happens to other members. When access is given back before the link expires, the link works again
- [ ] Each administrator gets their own link to a privacy export. It works without signing in, during the suspension and after it, until 24 hours have passed or that person is no longer an administrator
- [ ] Every link that opens nothing gives the same answer, a page in Portuguese that says neither why nor whether the export ever existed
- [ ] A file from before this change, whose maker is unknown, cannot be downloaded

## Comments

2026-12-24: Found in the review of pull request #1.
