# 11: Crossing alerts with active hours

**What to build:** A manager chooses whether a geofence alerts on entry, exit or both, and during which hours. Operators see the alerts in a list and acknowledge them.

**Blocked by:** 10 (Geofences and crossings)

**Status:** ready-for-agent

**Spec:** `../PRD.md`, user stories 13-16, 21-23

- [ ] Both switches are off on a new geofence
- [ ] Every crossing that qualifies raises its own alert, even when earlier ones were never acknowledged
- [ ] Processing the same crossing twice raises one alert
- [ ] Active hours take days of the week and a start and end time; empty means always
- [ ] A window that crosses midnight belongs to the day it starts. Tests cover just before, at and after each boundary
- [ ] Active hours use the time of the crossing in the organization's time zone
- [ ] A crossing outside active hours is still recorded
- [ ] Acknowledging shows who and when, and does not affect later alerts. There is no way to resolve an alert by hand
