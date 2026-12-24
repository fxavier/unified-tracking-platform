# 04: Sign in to an organization

**What to build:** A platform administrator creates an organization with its first administrator. That person signs in through Keycloak and sees their own organization, and nothing of any other.

**Blocked by:** 03 (Walking skeleton)

**Status:** done

**Spec:** `../PRD.md`

- [x] A platform administrator can create an organization, with a time zone that defaults to Africa/Maputo
- [x] Its administrator can sign in, see the organization and change its name, time zone and retention period
- [x] A person who belongs to several organizations can choose one; choosing one they do not belong to is refused
- [x] Requesting another organization's data by identifier returns 404 and the attempt is audited
- [x] With no organization set, the application role reads no rows from any tenant table
- [x] Tests can sign in as any user without a running Keycloak

## Comments

2026-12-24: Verified by HTTP tests, one test against a real Keycloak, and in Chrome: create an organization, follow the invitation, set a password and second factor, sign in, change settings, see the audit log. Row-level security hides other organizations' data completely, so UTP cannot tell a foreign identifier from one that never existed; both return 404 and are audited.
