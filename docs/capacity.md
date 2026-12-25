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
  forwarded by Traccar now use at most half of the connections, and what waits longer than 5 seconds is tried again by Traccar.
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

RESULTS

