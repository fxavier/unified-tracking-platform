# 14: Power disconnected alert

**What to build:** Members are alerted within minutes when a tracker reports that it lost external power, and the alert resolves when power returns. If the pilot shows that power loss is not reported reliably, set this ticket to `wontfix` instead of building it.

**Blocked by:** 02 (Tracker pilot measurements (TASK-075)); 12 (Offline alerts)

**Status:** ready-for-agent

**Spec:** `../PRD.md`, user stories 26

- [ ] The payload captured in the pilot is used as test data
- [ ] Losing power raises one alert, and restoring it resolves that alert
- [ ] Losing power again raises a new alert
- [ ] Trackers that never report their power state raise no such alert
