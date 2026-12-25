# Capacity and recovery

`infrastructure/load/simulate.py` makes invented trackers and members use a running UTP, and fails when a position is
missing, an alert or email is duplicated, or a target of specification §5 is missed. It needs only Python 3.11 or later.

```bash
docker compose up --build --wait            # locally; nothing to prepare
python3 infrastructure/load/simulate.py     # 100 trackers every 10 seconds, 20 members, 10 minutes
# stops UTP for 5 minutes, then restarts Traccar and UTP, then stops the database for a minute, with 3 minutes after each
python3 infrastructure/load/simulate.py --outage backend:300 --outage traccar,backend:30 --outage db:60
python3 -m unittest discover infrastructure/load     # its own tests, which need nothing running
```

`--help` lists the options. It ends with 0 when everything passed, 1 when something did not, and 2 when it refused.

## What it does

1. It creates an organization with an administrator and members, who follow the links in their emails, set a password and
   sign in through Keycloak. It registers trackers, vehicles and a geofence that a tenth of the vehicles crosses.
2. Two trackers deliver the 24 hours before, so that there is a whole day of history to ask for (8,640 positions each).
3. All trackers report through Traccar in their own protocol. Like real ones, they keep what is not confirmed and send it
   again. Each member asks for the map every 5 seconds, and for a day's history or its trips every 30.
4. It waits until everything is stored, compares each position with what was sent (time and place), each alert with the
   crossings of the routes, and each email with the alerts. At the end it looks at everything once more, after an outage not
   before one reconciliation has run (every 10 minutes), because that is when duplicates could appear. What is lost or
   duplicated is reported for the outage during which it was recorded.
5. It revokes its trackers. The organization stays, with its accounts.

"To the API" is the time from Traccar's receipt until any member could see a position. "To the map" is the time until each
member did, with the 5 seconds between two questions. Both use the server's clocks. Around an outage (from 10 seconds before
the first failure until 30 after the last) times are not judged, and a crossing may be noticed late or not at all, because
old positions raise no alerts. Losses and duplicates are always judged.

## Where it may run

Only against `http://localhost[:port]` and `https://staging.<domain>`. It refuses every other address, any redirect or link
out of the target, and an installation that answers under one of these names but says that it is another, such as
production behind a tunnel.

Staging needs these too (ticket 26 has not tried this yet):

- `--authority authority.pem` for the trackers' encrypted connection to `trackers.staging.<domain>:5027`.
- `--platform-email`, and in the environment `UTP_SIMULATOR_PASSWORD` and `UTP_SIMULATOR_TOTP_KEY`: a platform administrator
  who has signed in once, and the key of their second factor.
- A mailbox at `localhost:8025`. The simulated people have addresses that do not exist, so for the test staging must send its email to
  a Mailpit of its own, reached through a tunnel.
- `--outage by-hand` when you stop something yourself. The program stops services only on this computer.

## What the simulator found

- **Reading a history was slow because of exceptions** (fixed in ticket 35). For every position, Spring's record mapper asked the
  database driver for a type that it refuses, with an exception. In 4 minutes of load these were 1.27 million: 39% of the
  processor samples of UTP were in reading histories, and a database connection was held meanwhile. Rows are now mapped by hand.
- **A tracker's backlog kept members out** (fixed in ticket 35). Positions of one tracker wait for each other, and each held one
  of the 10 database connections while it waited: 8 of 10 were seen doing so. Members then got errors. Positions
  forwarded by Traccar now get only as many places as half of the connections, and what waits longer than 3 seconds is refused and tried
  again by Traccar, which itself waits 5 (`client.readTimeout`). It is not a strict half: a position that crosses a geofence
  needs a second connection for a moment, to write the alert.
- **A restart of Traccar lost about 3 seconds of positions** (fixed in ticket 35): 35 of 2,680. The next reconciliation could not
  find them. See "What a restart of Traccar can lose".
- **Traccar holds every position for 3 seconds** in case an older one follows, so about 3 of the 10 seconds are gone before UTP
  sees it. Its setting `server.buffering.threshold` decides this.
- **Traccar forgets positions that wait to be forwarded when their tracker disconnects** (a `NullPointerException` in its log). The
  reconciliation finds them within 10 minutes.
- **Under heavy overload an alert can carry the time of the position after the crossing**, because positions that arrive out of order
  raise no alerts. The simulator reports this as one missing and one unexpected alert.

## What a restart of Traccar can lose

By default Traccar confirms a position on arrival and stores it 3 seconds later. A tracker forgets what was confirmed, so what Traccar
had only in memory was lost. `infrastructure/docker/traccar/traccar.xml`, which production uses too, now sets
`server.delayAcknowledgement`. Traccar 6.16 then keeps its confirmation back until every position of the packet has been handled, which
includes storing it (`AcknowledgementHandler`, `ProcessingHandler.finishedProcessing`). Its documentation describes the setting as "Send device
responses immediately before writing it in the database", which can be read the other way round. `TraccarTests` proves the effect on
the real Traccar.

**What it costs:** a packet is confirmed after about 3 seconds instead of at once, and a tracker sends the next only then. Reports
every 10 seconds are not affected. A backlog is: with 50 positions in a packet, a tracker delivered about 16 per second, so one
hour at 10-second intervals takes about 25 seconds. A tracker must wait longer than 3 seconds for an answer; check this
setting on the first real one.

**Tried on 25 December 2026** with Traccar alone and 200 connections that send all the time. Each round stops it in the middle of about 4,000
confirmed positions and then looks for them:

| Traccar's database | Orderly stop, 4 rounds | Killed, 4 rounds |
|---|---|---|
| PostgreSQL 18, as in production | none lost | none lost |
| H2, locally, as it was | 0, 12, 80, 0 lost | 30, 84, 60, 30 lost |
| H2 with `DB_CLOSE_ON_EXIT=FALSE;WRITE_DELAY=0`, as it is now | none lost | none lost |

**What can still be lost:**

- The machine without power: nothing confirmed, as long as the database's disk keeps what it reported as written. Not tried.
- Traccar cannot write to its database: it logs "Failed to store position" and confirms all the same (`DatabaseHandler`). It still
  forwards the position to UTP and tries again for about an hour, but only from memory. If Traccar also stops in that time, the
  position is lost, and the reconciliation cannot find it. In production Traccar and UTP share one database server, so **an
  outage of the database is a greater risk there than the local run shows**, where Traccar has its own. Ticket 26 must try it.
- The database's disk is lost: everything after the latest restore time of the backup.
- A tracker without coverage for longer than its own memory lasts.

## Local results, 25 December 2026

**These are results of a developer's computer, not those of ticket 26.** They show that nothing is lost or duplicated and where UTP
is slow, not what staging can carry. The full hour of load (specification §10) belongs to ticket 26, as do outages of an hour.

The computer: Intel Core i9-9880H (16 threads), 16 GB of memory, macOS, Docker 29.10.2 with 16 processors and 7.75 GB. Everything runs on
it: the simulator, UTP, Traccar, Keycloak and the database. Production's machine has 2 processors and its own small database.
Other programs were in use, and the computer was often short of memory.

All runs: 100 trackers every 10 seconds (10 positions per second), 20 members, two histories of 24 hours. Times are p50 / p95 / slowest.

| Target of §5, 95th percentile | Under |
|---|---|
| Traccar's receipt to the API | 10 s |
| Traccar's receipt to the map | 10 s |
| 24-hour history | 500 ms |

### Final code (commit `2ecac3b`)

The commit names here and below are those of the branch of ticket 35. The runs were made before `main` (`b8d66cb`, logging and
staging) was merged into it again, and while a forwarded position could still wait 5 seconds for a place instead of 3.

**Normal load for 10 minutes**, 16:30 to 16:40: passed.

| | Result | Target |
|---|---|---|
| Positions sent / stored | 23,280 / 23,280 (17,280 of them of the day before) | none missing |
| Alerts / emails to 2 members | 36 / 72 | none missing or duplicated |
| To the API, 5,871 times | 3.216 / 3.994 / 4.290 s | p95 under 10 s: met |
| To the map, 116,896 times | 5.528 / 7.784 / 8.298 s | p95 under 10 s: met |
| 24-hour history, 200 requests | 0.062 / 0.155 / 0.615 s | p95 under 500 ms: met |
| Failed requests | none | none |

UTP used 0.22 of one processor on average. The computer's load was between 6 and 17.

At the time an unforeseen error could end a simulated member without failing the run. It did not happen in the runs with the final code: Python
reports such an end, none of their logs has one, and the 200 histories of this run are exactly what 20 members ask for in 10 minutes
(the map times are 99.6% of 20 for each position; the rest were on the map when a member first looked, or replaced before the next look).

**Three outages, one after another**, 15:45 to 16:21. In every one: nothing lost, nothing duplicated.

| | UTP stopped for 5 min | Traccar and UTP stopped for 30 s | Database stopped for 1 min |
|---|---|---|---|
| Length with load | 9 min | 4.5 min | 5 min |
| Positions sent / stored | 22,680 / 22,680 | 2,700 / 2,700 | 3,000 / 3,000 |
| Alerts / emails to 2 members | 11 / 22 | 21 / 42 | 19 / 38 |
| Everything stored after the load ended | 3 s | 2 s | 1 s |
| Failed requests of members, all during the outage | 1,688 | 353 | 284 |
| To the API | 3.295 / 3.985 / 4.401 s | 3.245 / 3.826 / 4.144 s | 3.220 / 3.897 / 4.218 s |
| To the map | 5.579 / 7.868 / 8.749 s | 5.521 / 7.806 / 8.137 s | 5.512 / 7.797 / 8.180 s |
| 24-hour history | 0.222 / **1.792 (not met)** / 2.294 s, of 44 | 0.075 / 0.152 / 0.240 s, of 53 | 0.058 / 0.129 / 0.175 s, of 60 |

The first column's positions include 17,280 of the day before. Times during an outage are not judged. The missed history target
belongs to a part that began while other programs kept the computer at a load of 116; the others had 5 to 55.

**UTP stopped for 5 minutes, repeated** on the same commit at a load of 4 to 11, 16:51 to 17:09: passed. 22,680 of 22,680 stored, 16 alerts, 32
emails, no duplicates. To the API 3.246 / 3.577 / 3.823 s, to the map 5.560 / 7.846 / 8.146 s, 24-hour history 0.059 / 0.096 / 0.200 s of 61. The
missed target did not happen again. Ticket 38 keeps it open until ticket 26 has measured it in staging.

**After the last changes** (commit `2c68cd4`: 3 seconds instead of 5, `main` merged in, the simulator misses no failure) a run of 3 minutes with normal
load passed: 19,080 of 19,080 stored, 10 alerts, 20 emails. It only shows that these still work and replaces no result above.

### Earlier code

These runs found the defects above. Their times are not valid for the final code.

| Run | Commit | Result |
|---|---|---|
| 10:05, 10 min, normal | `ad297c5` | 23,280 of 23,280 stored, no duplicates. To the API 3.2 / 5.0 / 22.1 s, to the map 5.7 / 8.0 / 33.3 s, history 0.30 / **4.15 (not met)** / 16.3 s. 41 requests of members failed |
| 12:42, 10 min, normal | `fe86a4e` | 23,280 of 23,280 stored, 36 alerts, 72 emails, no duplicates. To the API 3.2 / 3.6 / 4.1 s, to the map 5.5 / 7.8 / 9.4 s, history 0.07 / 0.15 / 1.8 s. Not passed: the simulator used 20 connections that had been closed |
| 13:04, outages | `5658695` | UTP stopped: all stored. Traccar restarted: **35 of 2,680 lost** |
| 14:12, outages | `bc2038b` | UTP stopped: all stored. Traccar restarted: **2 lost** (the local H2) |

## Limits of these results

- Ten minutes of load, not an hour. Longer effects (memory, table size, reconciliation of an hour) are not covered.
- The places for forwarded positions are one queue for all organizations. The backlog of one tracker can therefore delay everybody's
  positions, and a crossing that arrives late may raise no alert, because older positions raise none.
- How a machine with 2 processors behaves is not known.
- Stopping the machine, and an outage of the database that Traccar shares, were not tried.

