# 36: Monitoring that needs no staging

**What to build:** UTP itself notices each condition in the specification's alarm table and reports it in its logs, and Terraform describes the alarms made from them. Ticket 25 then connects the owner's address and triggers each alarm in staging.

**Blocked by:** 19 (Recover positions after an outage); 20 (Delete expired data)

**Status:** ready-for-agent

**Spec:** `specification-1.2.0.md` §9, "Alarms"

- [ ] Logs are structured JSON in production and readable locally
- [ ] An automated check fails if coordinates, tokens or email addresses appear in the logs
- [ ] UTP regularly reports: no positions for 15 minutes during the day, missing positions above 1%, quarantine above 1%, events incomplete for more than 10 minutes, a missed retention run, and undelivered alert emails. Each is tested as occurring and as ending
- [ ] "No positions" is not reported at night or while no tracker is registered
- [ ] Terraform describes an alarm for each of these and for a failed external health check, a failed or missing backup, low disk space and a certificate close to expiry. The address is a variable that is never in the repository. The health check runs outside the virtual machine
- [ ] Silence is noticed too: if UTP stops reporting, an alarm goes off
- [ ] Logs are kept for a limited time
- [ ] Each alarm links to a short runbook: what it means, what to check, what to do
- [ ] The extra monthly cost is estimated in `docs/runbooks/staging.md`
