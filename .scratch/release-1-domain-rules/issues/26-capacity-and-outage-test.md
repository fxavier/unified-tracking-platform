# 26: Capacity and outage test

**What to build:** Evidence that Release 1 meets its targets in staging, using simulated trackers and invented routes.

**Blocked by:** 12 (Offline alerts); 19 (Recover positions after an outage); 23 (Staging environment)

**Status:** ready-for-agent

**Spec:** `specification-1.2.0.md` §5 (non-functional) and §10

- [ ] 100 simulated entities report every 10 seconds for 1 hour, through Traccar, while 20 members use the map and history
- [ ] The 95th percentile from Traccar's receipt to the API is under 10 seconds, and under 500 ms for a 24-hour history
- [ ] Stopping UTP for 1 hour under that load loses no position. Sent and stored positions are counted and compared
- [ ] The same holds after restarting the virtual machine and after a short database outage
- [ ] No duplicate alert or email appears during recovery
- [ ] The simulator can be run again with one command, and only against staging or local
- [ ] Results, machine size and limits found are recorded in `docs/`. A missed target becomes a new ticket; targets are not changed

## Comments

2026-12-25: The command is `infrastructure/load/simulate.py` (ticket 35), and `docs/capacity.md` says what staging needs for it. Look closely at the database outage: Traccar shares the server with UTP there, and confirms positions that it cannot store. If it also restarts meanwhile, they are lost.

2026-12-25: Settle ticket 38 with this test: the 24-hour history missed its target in one local run.

2026-12-25: Three small points in `infrastructure/load/simulate.py`, to settle before the run in staging:

- `revoke()` stops at the first revocation that fails for good. The other trackers then stay active, and the original error is hidden.
- An answer that is not JSON during the preparation ends the program with 2 (refused) instead of 1 (failed).
- The answer to a request for trips is not checked to be JSON, as a history is.
