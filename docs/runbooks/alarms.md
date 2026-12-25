# When an alarm arrives

Alarms come by email from Amazon, to `alarm_email`. The name begins with the environment, such as `utp-staging-disk`, and the
rest is the name of a section below. A second message with `OK` says that the cause has ended.

Most alarms come from one line that the backend logs every five minutes (`Monitoring`). They need two such lines in a row, so
they arrive up to 10 minutes after the times below. The line's other numbers help to understand them; `stored`, `missing`
and `quarantined` count the last hour, and start again at zero when the backend restarts. To see the lines, open a shell on
the machine (see "Look inside" in `staging.md`):

```bash
sudo docker compose -p utp-production ps
sudo docker compose -p utp-production logs --no-log-prefix --since 1h backend | jq -r '"\(.["@timestamp"]) \(.level) \(.message)"'
```

The log is also in CloudWatch, in the group `/utp-staging/backend`, even when the machine is gone. Nothing in it says where
anyone was.

After a change, redeploying the version that runs now (`staging.md`) restarts what has changed and checks what is reachable.

## health

**Means:** from outside, the web address or the backend behind it has not answered for some minutes. People cannot use UTP.
Trackers keep what they record, and so does Traccar while it runs.

**Check:** whether `https://<domain>/actuator/health` opens in a browser. It shows which part is down. In the EC2 console,
whether the machine runs and passes its status checks. In the RDS console, whether the database is available. On the machine,
`docker compose ps`.

After a restore, UTP stays closed until everything that was removed is removed again: `UTP stays closed` in the backend's log, without
`UTP opens` after it. This alarm and `silence` last until then. If it does not finish, follow "If UTP does not start" in `restore.md`.
Never empty the list of removals or go back to an older version to get it open.

**Do:** restart what stopped: `sudo docker compose -p utp-production restart <part>`. If the machine does not react, reboot it
in the console; everything starts again by itself. If it began with a deployment, go back to the version before. If the name
is not found, check the name servers of the domain.

## silence

**Means:** the backend has not reported for 15 minutes. It is down, cannot check every organization, or its log does not
reach CloudWatch. Until this ends, the other alarms made from the log stay as they were.

**Check:** if `health` arrived too, start there. Otherwise look at the backend's log on the machine. With `Monitoring` lines
there, only the way to CloudWatch is broken: `sudo journalctl -u docker --since -1h | grep -i awslogs`. Without them, look for
`Scheduled work failed for organization`, which says for which organization the check failed and why.

**Do:** restart the backend. If one organization makes the check fail, that is a fault in UTP: keep the log entry and report it.

## no-positions

**Means:** between 6:00 and 18:00 in Maputo, no tracker of any organization has reported for 15 minutes, although
some are registered. A tracker without a satellite fix does report. The first quarter of an hour of the day does not count, nor
do organizations suspended for more than 30 days.

**Check:** `trackers` in the line. With only a few, they may all be parked, and nothing is wrong. Otherwise, whether `traccar` and
`tracker-tls` run, what they log, and the alarm `certificate`: trackers refuse one that has expired. Whether the SIM
operator has a fault.

**Do:** restart `traccar` or `tracker-tls`. What the trackers kept arrives afterwards.

At 18:00 this alarm ends by itself, even if the cause remains. Then it comes back after 6:15.

## missing-positions

**Means:** one of two things. More than 1% of the positions of the last hour reached UTP only because it fetched them from Traccar,
more than two minutes after Traccar had them. Or, for an hour, UTP could not fetch from Traccar at all, and nobody knows what is
missing. In the first case nothing is lost, but alerts were late or did not come.

**Check:** `missing` and `stored` in the line. After UTP was down this is expected and ends within about an hour. Otherwise, warnings
in Traccar's log about forwarding, and in the backend's `Reconciliation failed` or `Reconciling one tracker failed`.

**Do:** if the backend refuses what Traccar sends, both must have the same `UTP_TRACCAR_SECRET`; if it cannot fetch,
the same `UTP_TRACCAR_TOKEN`. Redeploy. If Traccar was down for longer than 14 days, older positions are lost.

## quarantine

**Means:** more than 1% of the positions of the last hour could not be used. Positions without a satellite fix are not counted,
because they are normal under a roof.

**Check:** with few trackers, one position may be enough. The organization sees the reasons in UTP, and with its permission so do you.
`NO_ASSIGNMENT`: the tracker is assigned to no vehicle at that time. `IN_THE_FUTURE` or `TOO_OLD`: its clock is wrong.
`INVALID_COORDINATES` or `INVALID_TELEMETRY`: Traccar reads its messages wrongly, perhaps after a new version of either.

**Do:** ask the organization to assign the tracker, from the right time. Correct the tracker's clock settings. For a wrong
reading, go back to the version before and report it.

## stuck-events

**Means:** something happened, such as a crossing, and for more than 10 minutes the alert about it could not be made. UTP tries
again every minute and loses none.

**Check:** errors in the backend's log. They repeat every minute.

**Do:** usually this is a fault in UTP. If it began with a deployment, go back to the version before. Never delete rows from
`event_publication`: each is an alert that nobody has seen.

## retention-missed

**Means:** for more than 26 hours, the expired data of one or more organizations was not deleted. UTP promises customers that it
is.

**Check:** `Expired data of organization` in the backend's log says which, and `Scheduled work failed for organization` says why.

**Do:** UTP tries again every hour and makes up for missed nights. Restart the backend if it logs nothing about it. If one
organization keeps failing, report it.

## alert-emails-unsent

**Means:** some alert has waited for more than 10 minutes to be sent to everyone who wants it. UTP tries for 24 hours and then gives
up. The alerts are in the web app in any case.

**Check:** `An email about alert ... was not sent` in the backend's log. `MailAuthenticationException`: the password.
`MailSendException`: the mail server refuses the address, or does not answer. Whether SES has paused sending, or still allows
only verified addresses. If Keycloak does not answer, UTP does not know the addresses.

**Do:** correct the settings and redeploy, or ask for sending to be allowed again in the SES console. If only one person's address is
refused, ask their organization to correct it.

## removals

**Means:** for more than 10 minutes, something that was removed is not in the list outside the database, or the list is not copied
away from the machine. UTP works, and nothing is lost yet. But if the database or the machine is lost now, erased data
and removed people come back (ADR-0022).

**Check:** `A removal was not written to the list` or `Scheduled work failed for organization` in the backend's log: UTP cannot write to
`/var/lib/utp/removals`. `sudo journalctl -t utp-removals --since -1h`: the machine cannot copy to its bucket. The alarm `disk`.

**Do:** make space, or give the directory back to its user: `sudo chown -R 1000:1000 /var/lib/utp/removals`. If the bucket refuses,
`terraform plan` shows what changed; apply it after approval. UTP and the machine then catch up by themselves within
a minute or two. Do not restore the database before this has ended.

## certificate

**Means:** the certificate of the web address or of the trackers' port expires soon, or cannot be read. **Trackers that check it
stop reporting when it expires.**

**Check:** `The certificate at ... could not be read` in the backend's log: then `web` or `tracker-tls` is down. Otherwise, from any computer:

```bash
echo | openssl s_client -connect <domain>:443 -servername <domain> 2> /dev/null | openssl x509 -noout -enddate
echo | openssl s_client -connect trackers.<domain>:5027 2> /dev/null | openssl x509 -noout -enddate
```

**Do:** for trackers there is a month: "Tracker certificate" in `staging.md`. Caddy renews the other by itself when a third of
its time is left, so half of that has passed without success: read the log of `web`. Port 443 must be reachable and the domain must
point to the machine.

## disk

**Means:** less than 15% of the machine's disk is free. When it is full, everything stops.

**Check:** `df -h /` and `sudo docker system df`.

**Do:** `sudo docker image prune -af --filter until=168h` removes versions that no longer run. If that is not enough, look for what
grows. A larger disk is a change in Terraform, applied after approval.

## database-disk

**Means:** less than 15% of the database's disk is free. When it is full, no position is stored.

**Check:** in the RDS console, how fast the free space falls. A new customer explains a steady fall. The alarm
`retention-missed` explains it too.

**Do:** raise `database_gigabytes` in Terraform and apply it after approval. RDS enlarges a disk while it runs, but cannot make it smaller again.

## backup

**Means:** for 26 hours RDS has announced no finished backup of the database. If the database were lost now, the newest data might be
too. On the first day of a new environment this is normal.

**Check:** in the RDS console, "Maintenance & backups": whether automated backups are on, and the latest restore time. If that is a
few minutes ago and last night's snapshot is there, only the announcement was lost, which Amazon does not rule out.

**Do:** if there is no snapshot of last night, make one by hand now. If automated backups were switched off, `terraform plan`
shows it; apply it after approval.
