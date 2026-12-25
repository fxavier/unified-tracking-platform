# 35: Load simulator, proven locally

**What to build:** One command simulates trackers and members against a running UTP, so that capacity and recovery are measured before staging exists. Ticket 26 then runs the same command in staging, at full length.

**Blocked by:** 12 (Offline alerts); 19 (Recover positions after an outage)

**Status:** ready-for-agent

**Spec:** `specification-1.2.0.md` §5 (non-functional) and §10

- [ ] One command makes 100 simulated trackers report every 10 seconds through Traccar, on invented routes, while 20 simulated members use the live map and history. Numbers and length are options
- [ ] It refuses every target except local and staging, and says why
- [ ] It counts sent and stored positions and compares them, and measures the 95th percentile of the time from Traccar's receipt to the API and of a 24-hour history
- [ ] It fails, with a clear message, when a position is missing, an alert or email is duplicated, or a target of §5 is missed
- [ ] Run locally: normal load; UTP stopped during the load; Traccar and UTP restarted; the database stopped for a short time. Each time nothing is lost and nothing duplicated
- [ ] Results, length of each run, machine and limits found are in `docs/`, which says that they are local results and not those of ticket 26. A missed target becomes a new ticket; targets are not changed
