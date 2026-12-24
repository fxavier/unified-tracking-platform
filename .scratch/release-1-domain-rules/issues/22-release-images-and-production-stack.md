# 22: Release images and the production stack (TASK-060)

**What to build:** Every commit on `main` produces versioned images, and one file starts the whole production stack from them on a single machine.

**Blocked by:** 07 (Positions on the live map)

**Status:** ready-for-agent

**Spec:** `specification-1.2.0.md` §3.1, §8.1 and §9

- [ ] CI builds the backend and web images once, tags them with the commit and publishes them. A deployment uses exactly those images
- [ ] Images run as a non-root user and contain no secret. CI fails on a known critical vulnerability that has a fix
- [ ] The production stack starts Caddy, the tracker TLS proxy, the backend, Keycloak in production mode and Traccar, using an external PostgreSQL
- [ ] Only HTTPS and the tracker TLS port are reachable from outside. The Keycloak console, Traccar's interface and `/internal` are not. An automated check proves it
- [ ] A Teltonika message sent over TLS reaches Traccar and then UTP
- [ ] In Traccar, automatic device registration is off and positions are kept for 14 days
- [ ] Every secret comes from outside the repository, and a missing one stops the start with a clear message
- [ ] Services restart after a reboot, and logs cannot fill the disk
- [ ] Returning to the previous version is one documented command, and migrations stay compatible with it

## Comments

2026-12-24: The repository is public. Treat published images, workflow logs and example files as public too.
