# 35: Load simulator, proven locally

**What to build:** One command simulates trackers and members against a running UTP, so that capacity and recovery are measured before staging exists. Ticket 26 then runs the same command in staging, at full length.

**Blocked by:** 12 (Offline alerts); 19 (Recover positions after an outage)

**Status:** done

**Spec:** `specification-1.2.0.md` §5 (non-functional) and §10

- [x] One command makes 100 simulated trackers report every 10 seconds through Traccar, on invented routes, while 20 simulated members use the live map and history. Numbers and length are options
- [x] It refuses every target except local and staging, and says why
- [x] It counts sent and stored positions and compares them, and measures the 95th percentile of the time from Traccar's receipt to the API and of a 24-hour history
- [x] It fails, with a clear message, when a position is missing, an alert or email is duplicated, or a target of §5 is missed
- [x] Run locally: normal load; UTP stopped during the load; Traccar and UTP restarted; the database stopped for a short time. Each time nothing is lost and nothing duplicated
- [x] Results, length of each run, machine and limits found are in `docs/`, which says that they are local results and not those of ticket 26. A missed target becomes a new ticket; targets are not changed

## Comments

2026-12-25: Done. The command is `infrastructure/load/simulate.py`; how to use it, all results and limits are in `docs/capacity.md`. Evidence for each criterion, in order:

1. The runs in `docs/capacity.md`. `--trackers`, `--members`, `--every` and `--minutes` are options
2. `test_simulate.py`: `Targets` (look-alike names, user names in addresses, other ports) and `Redirects` (a redirect or link out of the target; an installation that says it is another). CI runs these tests
3. The report of each run. "Receipt" is the server time that Traccar gives a position
4. `test_simulate.py`: `Verdict` and `Parts`. In real runs it failed for lost positions, for failed requests and for a missed target
5. Normal load and the three outages on commit `2ecac3b`: nothing lost, nothing duplicated
6. `docs/capacity.md`. One target was missed in one run, the 24-hour history: ticket 38

What the simulator found, all fixed here:

- Reading a history threw one exception for each position (`HistoryTests.readingAHistoryDoesNotThrowForEachPosition`).
- The backlog of one tracker took the database connections that members need (`TrackingTests.membersCanLookWhileManyPositionsOfOneTrackerWait`, `aPositionThatWaitsTooLongIsRefusedSoThatTraccarSendsItAgain`).
- A restart of Traccar lost the last 3 seconds of positions (`TraccarTests.confirmsAPositionOnlyOnceItIsStored`). Locally, its H2 database lost a few more when it stopped.

Decisions:

- Traccar's forwarded positions get only as many places as half of the database connections (one that raises or ends an alert briefly needs a second connection). What waits longer than 3 seconds gets a 503, and Traccar sends it again. All organizations share the places. The number of connections stays 10.
- `server.delayAcknowledgement` is on, in production too. A packet is confirmed after about 3 seconds, so a backlog arrives more slowly.
- Two of the 20 members get alert emails; the others have them switched off.
- Times are not judged from 10 seconds before an outage until 30 seconds after it. Losses and duplicates always are.
- Each run leaves its organization and its accounts behind, and revokes its trackers.

Limits, for ticket 26:

- The full hour, an outage of an hour and a restart of the machine were not tried here.
- In production Traccar shares the database server with UTP. While that is down, Traccar confirms positions that it cannot store and has them only in memory. Locally it has a database of its own, so this was not tried.
- The way to staging (mailbox through a tunnel, second factor, encrypted trackers) was not tried.
- A real tracker must wait longer than 3 seconds for its confirmation. Check this in the pilot.
