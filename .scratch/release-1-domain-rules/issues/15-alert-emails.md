# 15: Alert emails

**What to build:** Members who want them receive an email for each alert about an entity they can access.

**Blocked by:** 11 (Crossing alerts with active hours)

**Status:** ready-for-agent

**Spec:** `../PRD.md`, user stories 27-32

- [ ] Alert emails are on by default for Admin and Manager, off for Operator and unavailable to Viewer
- [ ] Members can change their own setting, and an administrator can change anyone's
- [ ] No email goes to a member without access to the entity, or to one removed between the alert and the sending
- [ ] The email gives the entity, alert type, geofence, time and a link, in Portuguese and in the organization's time zone, without coordinates
- [ ] One alert sends at most one email per member when processing is repeated, and a failed delivery is retried
- [ ] Tests capture outgoing email instead of sending it
