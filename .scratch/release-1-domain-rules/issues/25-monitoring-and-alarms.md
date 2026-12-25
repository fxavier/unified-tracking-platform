# 25: Monitoring and alarms (TASK-065)

**What to build:** The person who runs UTP is told when something is wrong before a customer calls.

**Needed from the user before starting:** the address that receives alarms.

**Blocked by:** 19 (Recover positions after an outage); 20 (Delete expired data); 23 (Staging environment)

**Status:** needs-info

**Spec:** `specification-1.2.0.md` §9, "Alarms"

- [ ] Each alarm in the specification's table exists: no positions, missing positions, quarantine, stuck events, failed health check, failed backup
- [ ] There are also alarms for a missed retention run, low disk space, a certificate close to expiry, and undelivered alert emails
- [ ] Each alarm was triggered on purpose in staging, arrived, and cleared when the cause ended
- [ ] The health check runs outside the virtual machine
- [ ] "No positions" does not fire at night or while no tracker is registered
- [ ] Each alarm links to a short runbook: what it means, what to check, what to do
- [ ] Logs are structured, are kept for a limited time, and contain no coordinates, tokens or email addresses. An automated check covers coordinates

## Comments

2026-12-25: Ticket 36 built all that needs no AWS account: the check in the backend, the alarms in Terraform, the runbook `docs/runbooks/alarms.md` and the check for private data in the logs. What is left here:

- The address, as `alarm_email` in `terraform.tfvars`. Then a plan for the owner to approve, and a deployment, which starts sending the backend's log to CloudWatch. AWS sends two messages to the address, and both have to be confirmed.
- Triggering each alarm in staging, and seeing it arrive and end.
- To look at in particular, because only AWS can show it: whether the alarm `backup` ends after the first night (it counts the event RDS-EVENT-0002 with a rule that has no target), whether the metric filters read the numbers, and whether Docker may write to the log group.
- The alarm for a failed restore test, once there is one.
