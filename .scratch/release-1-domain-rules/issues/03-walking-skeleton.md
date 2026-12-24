# 03: Walking skeleton

**What to build:** A developer starts the backend, web app and database with one command and sees a page that proves all three are connected. The same path is tested over HTTP in CI. This sets the repository layout of 1.2.0 §12 and the test pattern every later ticket follows.

**Blocked by:** 01 (Prove the dependency baseline (TASK-068))

**Status:** done

**Spec:** `../PRD.md`

- [x] One command starts everything locally, and the web page shows the backend's status, including its database
- [x] An HTTP-level test runs the whole backend against PostgreSQL + PostGIS in Testcontainers, connected as the restricted application role
- [x] The module-boundary check passes with the modules of 1.2.0 §3.2
- [x] A check fails if a table with an organization identifier lacks forced row-level security
- [x] CI runs the full build. This needs UTP to have its own repository and remote; ask the user before creating either

## Comments

2026-12-24: Built and verified locally: 5 of 5 backend tests, the web build, and the running stack in a browser with everything up, the database stopped and the backend stopped. The CI workflow had not run at this point.

The criterion about replacing the clock, email, Traccar and Keycloak in tests moved to the tickets that first use them (04, 06, 15, 16). Nothing exists yet to replace.

The browser check first failed: with the database stopped, requests waited 30 seconds and the page kept showing it as available. The connection pool now gives up after 3 seconds, and the check passes.

2026-12-24: Pushed to GitHub. CI was triggered, but GitHub did not start the jobs because of a billing problem on the account (run 51574152863). The same commands were run from a fresh clone instead. Remaining: a green CI run once billing is fixed.

2026-12-24: The user made the repository public, which removed the billing block. CI passed on Linux with Temurin 25 (run 51576692778).
