# 15: Alert emails

**What to build:** Members who want them receive an email for each alert about an entity they can access.

**Blocked by:** 11 (Crossing alerts with active hours)

**Status:** done

**Spec:** `../PRD.md`, user stories 27-32

- [x] Alert emails are on by default for Admin and Manager, off for Operator and unavailable to Viewer
- [x] Members can change their own setting, and an administrator can change anyone's
- [x] No email goes to a member without access to the entity, or to one removed between the alert and the sending
- [x] The email gives the entity, alert type, geofence, time and a link, in Portuguese and in the organization's time zone, without coordinates
- [x] One alert sends at most one email per member when processing is repeated, and a failed delivery is retried
- [x] Tests capture outgoing email instead of sending it

## Comments

2026-12-24: Verified by HTTP tests and in Chrome with a real mail server (Mailpit). A job looks for unsent alerts every 10 seconds, so a slow mail server never delays the recording of positions. Failed deliveries are retried every 5 minutes for a day. Names are stripped of line breaks before they reach a subject line.
