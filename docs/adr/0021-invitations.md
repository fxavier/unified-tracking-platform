---
status: accepted
---

# UTP keeps invitations, and a person joins only by accepting

Someone becomes a member of an organization only when they accept an invitation. Until then UTP keeps the pending membership itself, and the organization's administrator sees only what they typed. We chose this because an email address is enough to invite anyone, and an administrator who could see the name behind it, or be told whether it has an account, would learn something about people who have nothing to do with the organization.

Whoever is invited has a row in `member` whose identifier belongs to the invitation. No token carries it, so it gives no access, and role and entity access can be prepared on it. On acceptance it is replaced with the person's own.

## Considered Options

- **Keycloak's own invitations to an organization.** Tried with 26.8.4. The email and the page are in English, the link ends in Keycloak's account console, and following it is enough: the person does not sign in. The list of invitations holds the name from the account, and there is no way to refuse. UTP would still have to keep role and entity access, and would learn of the acceptance only from a later token. The texts and the return address need a theme and a setting for each organization.
- **A separate table for pending members.** Nothing could count them as members by mistake, but changing, withdrawing and giving access would each exist twice.
- **Adding people to the organization in Keycloak at once and only asking in UTP.** One flow for everybody, but it changes the account of someone who has not agreed to anything.

## Consequences

- Whatever reads `member` must leave out rows with `invited_until`, unless it means invited people too.
- Answers, errors, the member list and the audit log must not depend on whether an account exists. UTP therefore refuses the names that Keycloak would refuse, and the audit log does not say who refused an invitation. How long an answer takes is not hidden.
- Someone without an account is created in Keycloak and added to its organization at once, as before. Opening the link in the email that sets their password accepts the invitation, because the link carries a random key that exists nowhere else; UTP checks it. A link without the key, which anybody could send, only asks. The key is void once a later email is sent, or the invitation is answered or withdrawn. An account that exists but has never been used is asked explicitly, because it may have ignored an earlier organization's invitation on purpose.
- Keycloak writes that link's address, key included, to its own log when the person makes a mistake while setting the password. The key works only for the invited person, signed in, so whoever reads the log cannot use it themselves. They could send the person that link while the invitation is open, and the person would join without being asked; that takes access to the server's logs, so we accept it. Hiding it would also hide failed sign-ins.
- An account created for an invitation stays in Keycloak after the invitation is refused, withdrawn or expired, with the name and email that were typed. Another organization may have invited the same person since, which UTP cannot see. Deleting such an account is done in Keycloak by hand.
- UTP finds an invitation only through the link, or through the token of someone it created an account for: row-level security does not let it search all organizations for a person. Someone who loses the email has to be invited again.
- An organization has no member until its first administrator accepts. Until then UTP's staff can invite another one; afterwards they cannot, or they could let themselves in (ADR-0020).
