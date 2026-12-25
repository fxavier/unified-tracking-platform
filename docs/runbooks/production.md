# Running UTP in production

One machine runs everything except the database and email. `infrastructure/production/compose.yml` describes it, and
`infrastructure/production/test/run.sh` proves in CI that it works and exposes nothing private.

Only two ports accept connections from outside: 443 (people) and 5027 (trackers, encrypted). Let the firewall allow only
these two as well.

## First installation

1. **Machine:** Linux with Docker 27 or later and Docker's service enabled at startup. Copy `infrastructure/` to it.
2. **Database:** PostgreSQL 18 with PostGIS 3.6, not reachable from the internet. Run `database.sql` once as its
   administrator. The comment at its top shows how.
3. **Map:** follow `map.md` and put `mozambique.pmtiles` in a directory of its own.
4. **Tracker certificate:** run `tracker-certificate.sh /etc/utp/tls trackers.example.com`. Put `authority.pem` into every
   tracker, and move `authority.key` to a safe place away from the server. The user with number 99 (the proxy) must be
   able to read `tracker.pem`: `chown 99 tracker.pem`.
5. **Settings:** copy `example.env` to `/etc/utp/production.env`, run `chmod 600` on it and fill in every value.
   For `UTP_REMOVALS_DIR`, make a directory for user 1000 only: `install -d -o 1000 -g 1000 -m 700 /var/lib/utp/removals`. UTP writes
   there what was removed, so that it stays removed after the database is restored. **Copy the directory to another place every
   minute**, for example with `rsync` from cron, and let that copy forget files after 30 days, not sooner. It must survive the
   loss of this machine and of the database. Let the job `touch` the file `copied` in the directory each time it succeeds: then
   `removalsUnsafe` in the line `Monitoring` is 1 when the copying stops.
6. **Domain:** point it at the machine. Caddy then gets the certificate by itself, through port 443.
7. **Images:** they are at `ghcr.io/fxavier/utp-backend` and `utp-web`. If they are private, run `docker login ghcr.io`
   with a token that may only read packages.
8. **Start:** `infrastructure/production/deploy.sh /etc/utp/production.env <commit>`. The first start takes some minutes.
9. **First sign-in:** open the domain as `UTP_PLATFORM_EMAIL`. Keycloak asks for a new password and a second factor.
   Then remove `UTP_PLATFORM_PASSWORD` from use: it no longer works, but the variable must keep some value.

## New version

First replace `infrastructure/` on the machine with the one of the same commit, also when going back: a version may need
settings that another does not have. Then `deploy.sh /etc/utp/production.env <commit>`, where the commit is one on `main`
whose CI run is green. The script stops
before changing anything when a setting or an image is missing, and ends by checking what is reachable from outside.
People see an error for less than a minute. Trackers' positions are kept by Traccar and recovered afterwards.
`docs/capacity.md` says what a restart or an outage can still lose.

## Back to the previous version

`deploy.sh /etc/utp/production.env <previous commit>`

This works because every migration must leave the database usable by the version before it. So a column is removed or
renamed in two releases: first the code stops using it, and only the next release removes it. If a release broke this
rule, restore the database instead: `restore.md`.

A version from before the list of removals (migration V21) writes nothing to it. What is removed while it runs comes back if the database is restored to an earlier moment afterwards.

The version before invitations (migration V18) counts people who were only invited as members, and an invited administrator as an administrator. While it runs, nobody should remove an administrator or change their role: an organization could be left without one who can sign in.

## Keycloak's and Traccar's own screens

They answer only on the machine itself. Open a tunnel and then the address in your browser:

| | Tunnel | Address |
|---|---|---|
| Keycloak | `ssh -L 8090:127.0.0.1:8090 <machine>` | <http://localhost:8090/auth/admin/> |
| Traccar | `ssh -L 8092:127.0.0.1:8092 <machine>` | <http://localhost:8092/> |

Never open these ports in the firewall.

## Renewing the tracker certificate

It lasts two years. **Trackers that check it stop reporting when it expires**, so set a reminder a month before. The script
prints the date.

1. Bring `authority.key` and `authority.pem` back to `/etc/utp/tls` for a moment. With another authority, every tracker would
   need the new one.
2. Run `tracker-certificate.sh /etc/utp/tls trackers.example.com`, then `chown 99 /etc/utp/tls/tracker.pem`.
3. `docker compose -p utp-production restart tracker-tls`, because the proxy reads the file only when it starts.
4. Move `authority.key` away again.

## Changing a secret

Change it in the env file and run `deploy.sh` with the present version. Two need more:

- **Database passwords:** change them in the database first (`ALTER ROLE ... PASSWORD ...`).
- **`UTP_KEYCLOAK_CLIENT_SECRET` and the mail settings:** Keycloak read them only when it created the realm. Change them
  in its console too: Clients, `utp-backend`, Credentials; and Realm settings, Email.

## Logs

`docker compose -p utp-production logs --since 1h backend`. Each part keeps at most 100 MB. They never contain
coordinates, tokens, email addresses or raw messages from trackers. Keycloak therefore does not log failed sign-ins.

The backend writes one JSON object per line. To read them:
`docker compose -p utp-production logs --no-log-prefix backend | jq -r '"\(.["@timestamp"]) \(.level) \(.message)"'`

Where `UTP_LOG_GROUP` is set, the backend's log also goes to Amazon CloudWatch, which keeps it for 30 days.

## Alarms

Every five minutes the backend writes a line that starts with `Monitoring`, with numbers about itself. On AWS, Terraform makes
alarms from it. Elsewhere nobody is told unless something else reads these lines, and notices when they stop.
`alarms.md` explains each alarm.
