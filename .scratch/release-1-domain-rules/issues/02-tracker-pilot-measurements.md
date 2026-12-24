# 02: Tracker pilot measurements (TASK-075)

**What to build:** Four FMC130 trackers run in two vehicles for two weeks on Traccar's own interface, as in ADR-019. The pilot supplies the facts that later tickets depend on. A person has to fit the trackers and drive the routes.

**Blocked by:** None (can start immediately)

**Status:** ready-for-human

**Spec:** `../PRD.md`

- [ ] Payloads are captured and anonymized for normal driving, ignition on and off, and stored positions arriving after a gap
- [ ] External power is disconnected on purpose, and what Traccar receives is captured. The result says whether power loss is reported reliably
- [ ] Real coverage gaps are measured per operator, with a recommendation to keep or change the 2-hour offline default
- [ ] Battery readings are recorded, to help choose the low battery levels
