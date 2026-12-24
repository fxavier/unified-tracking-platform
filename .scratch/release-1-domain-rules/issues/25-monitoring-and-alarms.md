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
