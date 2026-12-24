# 19: Recover positions after an outage (TASK-074)

**What to build:** When UTP is down or a delivery fails, no position that Traccar received is lost. Traccar retries first, and a scheduled job then compares UTP with Traccar and submits what is missing through the normal ingestion path.

**Blocked by:** 07 (Positions on the live map)

**Status:** ready-for-agent

**Spec:** `specification-1.2.0.md` §3.3, §9 and FR-003

- [ ] After UTP has been unavailable for 1 hour, every position Traccar received in that hour is in UTP within 15 minutes of its return
- [ ] Positions that a tracker recorded much earlier, but delivered to Traccar during the outage, are recovered too
- [ ] Recovered positions follow the rules of normal ingestion: duplicates are ignored, late ones go to history, and none raises an alert that a late position must not raise
- [ ] The job runs every 10 minutes, continues from its last success after a failure, and never runs twice at once
- [ ] One tracker that fails does not stop the others
- [ ] The number of missing positions found is available as a metric. No coordinates are logged
- [ ] Traccar's retries are enabled, with a queue limit chosen for 1 hour of 20 trackers and recorded in the configuration
- [ ] Tests replace Traccar's API, including timeouts and partial results. One test runs against a real Traccar container

## Comments

2026-12-24: Traccar's API lists positions for one device with `GET /positions` and `deviceId`, `from`, `to`, `limit`, `offset`. `/reports/route` is deprecated. The documentation does not say which timestamp `from` and `to` filter. Check this first: if it is the time of the fix, a window over the last hours misses the second criterion, and a deeper sweep is needed after an outage.
