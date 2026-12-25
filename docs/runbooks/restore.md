# Restoring the databases

UTP, Keycloak and Traccar share one PostgreSQL server, so all three go back to the same moment. A backup still has what was
removed since that moment. UTP keeps a list of that outside the database (ADR-0022), and does it again when it starts:
erasures, removed members, withdrawn access, suspensions, expired data. **Until that is done UTP does not answer anybody,
also after a restart.** You do not have to switch anything on, but the list must be there before UTP starts.

What people added after the restored moment is lost.

## Steps

`<env>` is `/etc/utp/production.env`, `<version>` the commit that ran last, and `<list>` the directory in `UTP_REMOVALS_DIR`.
Do not start an older version than the one that wrote the list.

1. **Stop everything that uses the database.** Traccar too, or it goes on receiving:
   `docker compose -p utp-production stop web tracker-tls backend keycloak traccar`
2. **Check the list.** `ls <list> | grep json | tail -1` shows the newest entry; its name starts with the time, in UTC. There is one every
   night for each organization, so it cannot be older than a day. On a new machine, or if the directory is empty or behind,
   bring it back from its copy first, and give it to user 1000: `chown -R 1000:1000 <list>`. Never delete a file from it.
3. **Restore the server** to the last good moment, beside the old one. Do not touch the old one: it may still be needed. With
   dumps instead of a managed server, see "Restoring dumps".
4. **Point UTP to it:** change the host in `UTP_DB_URL`, `UTP_KEYCLOAK_DB_URL` and `UTP_TRACCAR_DB_URL` in `<env>`. The passwords
   are those of the restored moment. **On AWS, do not use `terraform/deploy.sh` from here on: see "After a restore on AWS".**
5. **Start:** `infrastructure/production/deploy.sh <env> <version>`. This is the command that removes everything again. It ends
   by itself when UTP is open. It gives up after some minutes; if UTP was still working, run it again.
6. **Read what it did:** `docker compose -p utp-production logs --no-log-prefix backend | jq -r '"\(.["@timestamp"]) \(.message)"' |
   grep -E "removals|administrator"`. It must say how many removals the
   database lacked, the time of the last one, and that all of them are done again. If it says nothing, the database lacked
   none, and nobody was signed out: do step 7 all the same. Compare with step 2: the times must agree.
   - `Organization ... has no administrator`: whoever became one after the restored moment was not a member yet. Agree with the
     customer who it is to be. UTP demands a second factor of every administrator, but this SQL does not. So, in this order:
     1. In Keycloak's console (step 7), open the person. Unless Credentials already shows "Otp", add "Configure OTP" under
        Details, Required user actions, and save. It applies when they next sign in.
     2. End all sessions (step 7, first point), and wait 6 minutes: a sign-in from before works for 5, and UTP accepts it for
        one more in case the clocks differ. Otherwise someone who signed in since step 5 would be administrator with only a password.
     3. Connect to the database `utp` as `utp_owner` (`UTP_DB_OWNER_PASSWORD` in `<env>`), and in one session run the following.
        The first line is needed, because without it the database shows no members. The last must answer `UPDATE 1`.

     ```sql
     SELECT set_config('app.tenant_id', '<organization>', false);
     SELECT user_id, role FROM member WHERE invited_until IS NULL;
     UPDATE member SET role = 'ADMIN', all_entities = true WHERE user_id = '<person>' AND invited_until IS NULL;
     ```
7. **In Keycloak's console** (`production.md` says how to open it), choose the realm `utp`:
   - Always end all sessions: Sessions, Action, "Sign out all active sessions". Someone who signed out since the restored moment,
     perhaps because their phone was stolen, is signed in again there. UTP does this by itself only when it found removals to repeat.
   - Repeat what was changed directly there since the restored moment: disabled accounts, platform administrators, second
     factors that were reset.
8. **Tell people:** they have to sign in again. Whoever changed their password since the restored moment has the old one again
   and must change it once more. Whatever they added since has to be entered again, trackers that were moved to another vehicle
   above all.
9. **Look:** the map shows new positions within a few minutes. Positions that Traccar has and UTP lacked arrive with the
   next reconciliation, within 10 minutes. What trackers sent between the restored moment and step 1 is gone, because Traccar
   lost it too.

## After a restore on AWS

Terraform still knows only the old database. `terraform/deploy.sh` writes `/etc/utp/production.env` anew with the address in the setting
`/utp-<environment>/settings`, so it would bring UTP back to the old database, with everything that was removed. It therefore stops
while the two differ. A new machine has no such file yet and cannot notice: **do not replace the machine either.**

Until Terraform manages the restored database (ticket 24), deploy on the machine itself, with the files of the version that runs:
`/opt/utp/<version>/infrastructure/production/deploy.sh /etc/utp/production.env <version>`. Do not change the setting by hand,
because the next `terraform apply` would put the old address back.

## If UTP does not start

The alarms `health` and `silence` go off meanwhile, and end when UTP is open. To read why:

```bash
docker compose -p utp-production logs --no-log-prefix backend | jq -r 'select(.level == "ERROR") | .stack_trace // .message' | grep -E '^(Caused by|[a-z.]+\.[A-Z])' | tail -5
```

It tries again by itself, and repeating is always safe.

| It says | Do |
|---|---|
| `The list of removals is empty` | Bring the list back (step 2). Only if every copy is lost: tell the owner first, because erased data and removed people come back. Then `touch <list>/accepted`, and UTP starts without it |
| `UTP_REMOVALS_DIR must be a directory` | Make it, and `chown -R 1000:1000 <list>` |
| `A newer version of UTP recorded` | Start the version that wrote the list |
| `I/O error`, `Connection refused` or `401` for Keycloak | Get Keycloak running; UTP needs it to remove people there |

## Restoring dumps

For a server without point-in-time recovery. A dump is only as good as its moment, so make the three right after each other:

```bash
for name in utp keycloak traccar; do pg_dump -Fc -f $name.dump $name; done
```

To restore, as the server's administrator, for `utp` (owner `utp_owner`), `keycloak` (owner `keycloak`) and `traccar` (owner
`traccar`):

```bash
psql -d postgres -c 'ALTER DATABASE utp RENAME TO utp_lost' -c 'CREATE DATABASE utp OWNER utp_owner' \
  -c 'REVOKE CONNECT ON DATABASE utp FROM PUBLIC' -c 'GRANT CONNECT ON DATABASE utp TO utp_app'   # the last one only for utp
pg_restore --exit-on-error -d utp utp.dump
```

Remove the `_lost` databases once you are sure. They still hold what was erased, so do not keep them longer than 14 days.

## Testing a restore

Never point a test at production's list, Keycloak or Traccar: give it its own server, a **copy** of the list, and a mail server
that delivers nothing.

`infrastructure/production/test/run.sh` does all of this on every change, with real databases, Keycloak and Traccar.

### By hand, on your own computer

This uses the development environment (`docker compose`, see `CLAUDE.md`), from the root of the repository, in `bash`. Here Traccar
keeps its data in a volume, not on the database server. Keycloak's console cannot be reached here, so step 7 above is left out.

The whole development environment goes back to step 4, so do nothing else in it meanwhile. The organization you create here stays
in it afterwards.

1. `docker compose up --build --wait`, and sign in at <http://localhost:8080> as `platform@utp.local` / `platform`. Create an
   organization. Open <http://localhost:8025>, follow the invitation and set a password and second factor.
   Then sign in again, with the next code: the one you just used for the set-up is refused.
2. As that administrator: create two vehicles, register a tracker for each (any 15 digits) and assign them. Invite a second
   person (Leitor, all vehicles) and accept in a private window.
3. After half a minute Traccar knows the trackers. Send a position for each, with the tracker's number as `id`:
   `curl "http://localhost:5055/?id=<tracker>&lat=-25.9&lon=32.6&timestamp=$(date +%s)&speed=10"`. Both appear on the map.
4. **Back up:**

   ```bash
   mkdir -p /tmp/utp-restore
   for name in utp keycloak; do docker compose exec -T db pg_dump -U utp_owner -Fc $name > /tmp/utp-restore/$name.dump; done
   docker compose stop traccar
   docker run --rm -v utp_traccar:/data -v /tmp/utp-restore:/backup alpine tar cf /backup/traccar.tar -C /data .
   docker compose start traccar
   ```
5. **Remove:** in the web app, remove the second person (Membros) and erase everything about one vehicle (Privacidade). After half
   a minute the erasure is shown as finished.
6. **Lose and restore:**

   ```bash
   docker compose stop web backend keycloak traccar
   for name in utp keycloak; do
     owner=$name; [ $name = keycloak ] || owner=utp_owner
     docker compose exec -T db psql -U utp_owner -d postgres -c "ALTER DATABASE $name RENAME TO ${name}_lost" -c "CREATE DATABASE $name OWNER $owner"
     docker compose exec -T db pg_restore -U utp_owner --exit-on-error -d $name < /tmp/utp-restore/$name.dump
   done
   docker run --rm -v utp_traccar:/data -v /tmp/utp-restore:/backup alpine sh -c 'rm -rf /data/* && tar xf /backup/traccar.tar -C /data'
   ```
7. **See that it stays closed.** Without Keycloak it cannot finish. `docker compose up -d --no-deps web backend` must fail with
   `dependency backend failed to start`. `docker compose logs backend | grep "stays closed"` finds a line, and
   <http://localhost:8080> does not answer.
8. **Start:** `docker compose up --wait`, then `docker compose logs backend | grep -i "removals"`. Other lines show up too, also from
   the failed start. The last one from `RestoredDatabase` must say that all removals are done again.
9. **Check:** sign in as the administrator, which you have to do again. The second person is not under Membros, and when they sign
   in they belong to no organization. The erased vehicle has no position on the map and no history; the other one has. Auditoria
   shows "Base de dados restaurada" twice. Half a minute later the erasure under Privacidade is finished again.
10. `docker compose restart backend`: UTP opens after about 15 seconds, and the log says nothing new about removals.
11. Clean up: `docker compose exec db psql -U utp_owner -d postgres -c 'DROP DATABASE utp_lost' -c 'DROP DATABASE keycloak_lost'`,
    `rm -r /tmp/utp-restore`, `docker compose down`.
