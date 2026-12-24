# 11: Crossing alerts with active hours

**What to build:** A manager chooses whether a geofence alerts on entry, exit or both, and during which hours. Operators see the alerts in a list and acknowledge them.

**Blocked by:** 10 (Geofences and crossings)

**Status:** done

**Spec:** `../PRD.md`, user stories 13-16, 21-23

- [x] Both switches are off on a new geofence
- [x] Every crossing that qualifies raises its own alert, even when earlier ones were never acknowledged
- [x] Processing the same crossing twice raises one alert
- [x] Active hours take days of the week and a start and end time; empty means always
- [x] A window that crosses midnight belongs to the day it starts. Tests cover just before, at and after each boundary
- [x] Active hours use the time of the crossing in the organization's time zone
- [x] A crossing outside active hours is still recorded
- [x] Acknowledging shows who and when, and does not affect later alerts. There is no way to resolve an alert by hand

## Comments

2026-12-24: Verified by HTTP tests and in Chrome. Events go through Spring Modulith's publication registry, so an alert that could not be raised is raised within minutes; a test makes the first attempt fail. Handled events are deleted at once and hold identifiers only. Active hours include their start and exclude their end; equal start and end mean 24 hours.
