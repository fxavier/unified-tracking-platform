# 38: A 24-hour history missed its target on a busy machine

**What to build:** Certainty whether a 24-hour history meets its target in staging, and a remedy if it does not.

**Blocked by:** 26 (Capacity and outage test)

**Status:** needs-triage

**Spec:** `specification-1.2.0.md` §5 (non-functional)

In one local run of ticket 35 the 95th percentile of a 24-hour history was 1,792 ms (44 requests, the slowest 2,294 ms). The target is under 500 ms. The part of the run in which UTP was stopped for 5 minutes began while other programs kept the computer at a load of 116. Repeated on the same commit at a load of 4 to 11 it was 96 ms (61 requests), and 155 ms in 10 minutes of normal load (200 requests). That the load was the cause is likely, not proven. All numbers are in `docs/capacity.md`.

- [ ] Ticket 26 has measured the 24-hour history in staging, under normal load and after each outage, with the processor load of the machine beside it
- [ ] If the target is met there, this ticket is closed with those numbers
- [ ] If not, the cause is found and removed. The target is not changed
