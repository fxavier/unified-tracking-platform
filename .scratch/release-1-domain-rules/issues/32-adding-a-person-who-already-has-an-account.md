# 32: Adding a person who already has an account

An administrator who adds the email address of someone from another organization sees the name that person has in Keycloak, and that person becomes a member without being asked. Decide whether they have to accept first.

**Blocked by:** None

**Status:** in progress

**Decision of the owner, 2026-12-24:** a person who already has an account must accept before becoming a member of another organization. Until then the administrator sees only what they typed, and must not learn from UTP's answer whether the email address already has an account. A person without an account keeps the present flow: an invitation by email, which they have to follow anyway.

**Design:** `docs/adr/0021-invitations.md`

- [ ] A person who already has an account is no member until they accept: no access, no alert emails, not counted as an administrator
- [ ] Until then the administrator sees the email and name they typed, and nothing from Keycloak
- [ ] UTP answers the same for an address with and without an account: status, fields, errors, member list and audit log
- [ ] The invited person gets an email in Portuguese whose link shows the invitation, which only they can accept or refuse
- [ ] A person without an account sets a password from the email and becomes a member by opening the link in it, with no further question
- [ ] Role, access to the whole fleet and access to single vehicles can be set and changed before acceptance, and apply from then on
- [ ] A second factor is required of a future administrator only once they accept, unless the invitation created their account
- [ ] The administrator sees who is still invited and until when, and can withdraw the invitation; it then cannot be accepted
- [ ] Inviting the same person again sends the email again and keeps one invitation; a member cannot be invited
- [ ] An invitation expires after 7 days, and what was typed is deleted with the organization's retention period
- [ ] Creating an organization whose first administrator already has an account works the same way, and UTP's staff can invite another first administrator until one has accepted
- [ ] When a step fails in the middle, or two requests coincide, nobody becomes a member without having accepted, and trying again works

## Comments

2026-12-24: Found in the review of pull request #1.
