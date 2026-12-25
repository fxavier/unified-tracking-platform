# Capacity and recovery

`infrastructure/load/simulate.py` makes invented trackers and members use a running UTP, and fails when a position is
missing, an alert or email is duplicated, or a target of specification §5 is missed. It needs only Python 3.11 or later.

```bash
docker compose up --build --wait            # locally; nothing to prepare
python3 infrastructure/load/simulate.py     # 100 trackers every 10 seconds, 20 members, 10 minutes
python3 infrastructure/load/simulate.py --minutes 12 --outage backend --for 300     # stops UTP for 5 minutes meanwhile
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
   crossings of the routes, and each email with the alerts. After an outage it also waits for one reconciliation, which
   runs every 10 minutes, because that is when duplicates could appear.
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
