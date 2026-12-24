# 04: Sign in to an organization

**What to build:** A platform administrator creates an organization with its first administrator. That person signs in through Keycloak and sees their own organization, and nothing of any other.

**Blocked by:** 03 (Walking skeleton)

**Status:** ready-for-agent

**Spec:** `../PRD.md`

- [ ] A platform administrator can create an organization, with a time zone that defaults to Africa/Maputo
- [ ] Its administrator can sign in, see the organization and change its name, time zone and retention period
- [ ] A person who belongs to several organizations can choose one; choosing one they do not belong to is refused
- [ ] Requesting another organization's data by identifier returns 404 and the attempt is audited
- [ ] With no organization set, the application role reads no rows from any tenant table
- [ ] Tests can sign in as any user without a running Keycloak
