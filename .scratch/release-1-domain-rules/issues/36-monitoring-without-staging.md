# 36: Monitoring that needs no staging

**What to build:** UTP itself notices each condition in the specification's alarm table and reports it in its logs, and Terraform describes the alarms made from them. Ticket 25 then connects the owner's address and triggers each alarm in staging.

**Blocked by:** 19 (Recover positions after an outage); 20 (Delete expired data)

**Status:** done

**Spec:** `specification-1.2.0.md` §9, "Alarms"

- [x] Logs are structured JSON in production and readable locally
- [x] An automated check fails if coordinates, tokens or email addresses appear in the logs
- [x] UTP regularly reports: no positions for 15 minutes during the day, missing positions above 1%, quarantine above 1%, events incomplete for more than 10 minutes, a missed retention run, and undelivered alert emails. Each is tested as occurring and as ending
- [x] "No positions" is not reported at night or while no tracker is registered
- [x] Terraform describes an alarm for each of these and for a failed external health check, a failed or missing backup, low disk space and a certificate close to expiry. The address is a variable that is never in the repository. The health check runs outside the virtual machine
- [x] Silence is noticed too: if UTP stops reporting, an alarm goes off
- [x] Logs are kept for a limited time
- [x] Each alarm links to a short runbook: what it means, what to check, what to do
- [x] The extra monthly cost is estimated in `docs/runbooks/staging.md`

## Comments

2026-12-25: Done. The backend checks itself every five minutes and logs one line with numbers (`Monitoring`). Terraform makes the alarms from that line and one from its absence (`infrastructure/terraform/utp/monitoring.tf`). Evidence for each criterion, in order:

1. `infrastructure/production/test/run.sh` starts the production stack and fails if a line of the backend's log is not JSON. **It has not run yet with this change; CI runs it.** Tried by hand: the packaged backend with production's setting wrote 71 lines, all JSON, with the numbers as fields of their own. Keycloak writes JSON too. Locally the lines stay text
2. `LogWatch`, which `HttpTest` uses: every test through the API fails if the backend logged coordinates, a token or an email address meanwhile. `LogTests` proves that each kind is noticed; with a line that logged positions put in on purpose, all 7 `TrackingTests` failed. `run.sh` checks the logs of all parts of the stack
3. `MonitoringTests`: `noPositionsForAQuarterOfAnHour`, `positionsThatTraccarFailedToForward`, `positionsInQuarantine`, `eventsThatNobodyHandled`, `aMissedRetentionRun`, `alertEmailsThatCannotBeDelivered`
4. `MonitoringTests.silenceAtNightIsNormal`, `noPositionsForAQuarterOfAnHour`, `aSuspendedOrganizationCountsWhileItsPositionsAreRecorded`
5. `terraform test`: `someone_is_told_about_every_alarm`, `the_health_check_runs_outside`. The address is the variable `alarm_email`, marked sensitive. For the certificates, `MonitoringTests.aCertificateCloseToExpiry`
6. `terraform test`: `silence_is_an_alarm_too`; `MonitoringTests.whatCouldNotBeCheckedIsNotReported`
7. `terraform test`: `logs_are_kept_for_a_limited_time` (30 days in CloudWatch); on the machine 100 MB for each part, as before
8. `docs/runbooks/alarms.md`; the first of the Terraform tests checks that each alarm links to the section with its name, and the sections were compared with the names by hand
9. "It costs" in `docs/runbooks/staging.md`: up to 6 US dollars a month, about 2 while Amazon's free amounts are not used otherwise

Decisions:

- Day is 6:00 to 18:00 in Maputo, and silence counts from 6:00 at the earliest.
- A position without a satellite fix does not count as quarantined for the 1%, because it says nothing about a mapping or a clock, and is normal under a roof.
- A position counts as missing if Traccar had it for more than two minutes when UTP fetched it. Otherwise every deployment would raise the alarm.
- The alarm for missing positions also goes off when UTP could not fetch from Traccar for an hour, because then nobody knows what is missing.
- Both percentages are of the last hour. They are counted in memory, so that nothing has to be counted in the large tables, and start again when the backend restarts.
- If the check fails for one organization, UTP reports nothing, and the alarm for silence goes off.
- Only the backend's log goes to CloudWatch. The others stay on the machine.
- Keycloak no longer logs failed sign-ins, because it logged the address that was typed (ADR-0021 is corrected).

Limits:

- Nothing was tried on AWS. Ticket 25 does that.
- With few vehicles, "no positions" and the two percentages can go off when nothing is wrong: all of them parked, or a single bad position among fewer than 100.
- Alarms arrive up to 10 minutes after the times in the specification, because they need two reports in a row.
- When Traccar forwards nothing at all, about a fifth of the positions are not counted as missing, because UTP fetches them within two minutes.
- The specification's alarm for a failed restore test belongs to the restore itself (tickets 24 and 37).

2026-12-25: The first run in CI and the independent review found these points, all fixed.

- The new check found a real leak: when a privacy export could not be sent, the server's log quoted the mail server's answer, and with it the administrator's address. Keycloak's answers could get there the same way. `PrivateFailures` now lets only the kind of such a failure through, for every request; it replaces the guard that invitations had. Shown by `DownloadTests.aPrivacyExportThatCannotReachEveryAdministratorIsNotKept`, `SuspensionTests.anExportThatCannotBeDeliveredIsNotKeptOrRecorded` and `LogTests.failuresOfOtherSystemsAreNotQuoted`, which all failed without it.
- `LogWatch` took the name of a library in stack traces for a token. It now also reads what is logged while UTP starts and between two tests; such a finding fails the next test and says so.
- A position that waited in quarantine for its tracker's assignment was counted as missing when it was stored: `MonitoringTests.aPositionThatWaitedInQuarantineWasNotMissing`.
- `run.sh` checks that the backend reports each number that `monitoring.tf` uses.

Full backend run on 2026-12-25, with these fixes: 250 tests, no failures. `terraform fmt`, `validate` and `test` pass. `run.sh` has not run with these changes; CI runs it.
