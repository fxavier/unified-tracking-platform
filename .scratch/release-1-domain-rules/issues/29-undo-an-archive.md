# 29: Undo archiving an entity

An archived vehicle cannot be brought back, and its plate cannot be registered again while it exists. After archiving by mistake, the only way out in the web app is to erase its history and delete it.

**Decision (owner, 2026-12-24):** an archived vehicle or asset can be brought back. Its plate stays reserved while the archived entity exists, as before.

**Blocked by:** None

**Status:** in-progress

- [ ] Whoever may archive an entity can bring it back, with its name, plate, settings and history as they were; it is audited, and the audit page names it
- [ ] Another organization, a member without access to the entity, a role that may not archive, and support access cannot
- [ ] The plate of an archived vehicle cannot be registered again
- [ ] It comes back without a tracker, also when the archive had left an assignment open, and a tracker can be assigned to it again
- [ ] Bringing back an entity that is in use, or doing it twice, changes nothing: its tracker stays and nothing more is audited
- [ ] Archiving, bringing back and deleting the same entity at once run one after the other; one that was deleted meanwhile is not found
- [ ] Bringing it back raises no alert by itself: not for the silence while it was archived, nor because of what its previous tracker had last reported about speed, battery or geofences. Conditions left open end
- [ ] The fleet page offers it next to archived entities, in Portuguese, and says that a tracker has to be assigned again

## Comments

2026-12-24: Found in the review of pull request #1.
