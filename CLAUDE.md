# CLAUDE.md

This file provides guidance to Claude Code (claude.ai/code) when working with code in this repository.

## Current state

UTP (Unified Tracking Platform) is a multi-tenant vehicle-tracking product for Mozambique. The software of Release 1 is built, except the power alert, which waits for a pilot with real trackers. It has not run in production. The open tickets in `.scratch/release-1-domain-rules/issues/` say what is missing and who it waits for.

- `specification-1.2.0.md` is the approved spec and the source of truth. Read the relevant section before working on a task.
- `.scratch/release-1-domain-rules/PRD.md` amends 1.2.0 and wins where they disagree. It changes fleet, trips, geofences, alerts, history access, erasure, suspension and support access, so check it before working on any of those. It also lists what is still undecided.
- `CONTEXT.md` is the glossary. Use its terms in code, API and UI.
- `specification.md` (1.1.0) is superseded. Use it only for the task definitions that 1.2.0 §11 refers to "as in 1.1.0" (e.g. TASK-001 to TASK-017).
- `specification-review.md` explains why 1.2.0 differs. Where they disagree (e.g. partitioning), 1.2.0 wins.
- `spikes/task-068/` is the finished dependency spike, approved on 2026-12-24. Use it as an example for JPA with geography columns and MapStruct; do not extend it.

The target repository layout is in §12 (`apps/backend`, `apps/web`, `infrastructure`, `docs`).

**Git:** this folder is its own repository, with the public remote `fxavier/unified-tracking-platform`. If git ever resolves to `/Users/xavier`, stop: that is an unrelated project.

## Commands

```bash
docker compose up --build --wait     # everything: web on :8080, backend on :8081, database on :5432
infrastructure/map/extract.sh        # once: the map's background (324 MB)

# from apps/backend (JDK 25; everything except ModularityTests needs Docker)
./mvnw clean verify                  # required before declaring a task complete
./mvnw test -Dtest=ModularityTests   # one test class; add #methodName for one test

# from apps/web
npm ci && npm run build              # type-check and build
npm run dev                          # dev server, proxying to the backend on :8081

# load and recovery against the running stack; its options and results are in docs/capacity.md
python3 infrastructure/load/simulate.py
```

Also running locally: Keycloak at `/auth`, Traccar on :8082 (trackers on :5027, and `curl` on :5055 with the OsmAnd protocol), and every sent email on :8025. Sign in as `platform@utp.local` / `platform`, create an organization, and follow the invitation in the mailbox.

There is no separate lint step. CI (`.github/workflows/ci.yml`) runs the backend and web builds, then starts the production stack from the images (`infrastructure/production/test/run.sh`, which needs about 4 GB of memory) and publishes them from `main`. Runbooks are in `docs/runbooks/`. The user approves every `terraform apply` and `terraform destroy`, and every change to the bootstrap stack, for the exact plan shown; never run one without that.

**Tests:** extend `HttpTest` and test through the HTTP API. It runs the whole backend against PostgreSQL + PostGIS, connected as the restricted role `utp_app`. Flyway connects as `utp_owner`, so tables it creates are never owned by the application. `TenantIsolationTests` fails for any table with an `organization_id` that lacks forced row-level security, and `EndpointSecurityTests` for any endpoint without `@PreAuthorize`. Traccar, Keycloak, email and the clock are replaced by fakes; move time with `clock.advance(...)` and run a scheduled job with `runJob("Class.method")`. `KeycloakTests` and `TraccarTests` prove that the fakes behave like the real ones, so when you change a fake, change them too.

## Architecture

A modular monolith (`com.utp.*`) on Spring Boot and Spring Modulith, with PostgreSQL + PostGIS, Keycloak and a React web app. Trackers report to Traccar, which forwards positions to the backend over HTTP. Versions are defined only in spec §2.

**Modules** (§3.2): `organization`, `fleet`, `tracking`, `geofencing`, `alerts`, `reporting`, `audit`, `integrations`. A module's public API sits in its root package and the implementation is package-private in `internal`, as in the spike's `geofencing` module; `ModularityTests` enforces this. Each module's `package-info.java` lists the modules it may depend on. Modules call each other's APIs, but `alerts` is driven by events. `tracking` must not depend on `geofencing`: it defines `PositionBatchProcessor`, which `geofencing` implements.

**Ingestion** (§3.3) handles each batch in one transaction: resolve the source, set the tenant, validate, resolve the entity, insert, update `latest_position`, evaluate geofences.
- The entity comes from `source_assignment` at `recorded_at`, not at arrival time, so late positions belong to the vehicle that carried the tracker then.
- Only rows actually inserted continue past `ON CONFLICT DO NOTHING`. This is what makes Traccar retries and reconciliation safe.
- Events are published for transitions only, never per position. Listeners must be idempotent.
- Traccar reports speed in knots; UTP stores km/h.

**Tenant isolation** (ADR-012) is enforced in the application, by forced row-level security and by composite foreign keys on `organization_id`.
- The tenant is set per transaction with `set_config('app.tenant_id', ?, true)`. Without it, queries return no rows rather than failing.
- `source_directory` is the only exception to row-level security, because it is read before the tenant is known. It must hold identifiers only.
- Bind the tenant before the transaction starts: `Tenant.runAs(id, () -> transaction...)`. Scheduled jobs go through `Organizations.forEach`.
- Permissions live in UTP, not in Keycloak roles. Every request checks both the permission and entity access (`all_entities` / `member_entity_access`).

**When you add something, also connect it to these:**
- Data that shows where an entity was: implement `EntityDataHolder` (erasure) and declare an `ExpiringData` bean (retention).
- Anything that removes data or withdraws access, or gives back what such a change took: call `Removals.record` in the same transaction and implement `RepeatableRemoval`, or it comes undone when the database is restored (ADR-0022). Identifiers and times only.
- Anything that shows history: go through `HistoryRequests`, which checks access and records the purpose.
- Anything that reads `member`: leave out those who are only invited (`invited_until`), and tell an administrator nothing that depends on whether an email address has an account (ADR-0021).
- An alert: ask `Suspensions.silence`, because nothing during a suspension may raise one.
- An endpoint UTP's staff may open with support access: add it to `SupportAccess`. Everything else stays closed to them.
- An audited action: add its label in `AuditPage.tsx`. A new kind of removal is audited as `REAPPLIED_<kind>`.
- A setting: add it to `infrastructure/production/compose.yml` and `example.env`.
- A job or email whose failure someone must hear about: add a number to `Monitoring`, an alarm to `infrastructure/terraform/utp/monitoring.tf` and a section to `docs/runbooks/alarms.md`.
- Anything the browser loads: it must come from UTP itself. The content security policy in `apps/web/Caddyfile` blocks the rest.

**Persistence:** JPA for registries; `JdbcClient` for positions, geofences and everything derived from them. Flyway owns the schema and Hibernate only validates it. JTS points are `(longitude, latitude)`. Records are mapped by hand, so MapStruct has not been needed; if you add it, copy the compiler settings from the spike, which fail the build on unmapped properties. Lombok is not used. The web app likewise does without shadcn/ui, React Hook Form and Zod from spec §2; its few shared components are in `ui.tsx`.

## Project rules

From spec §13; read it in full before implementing.

- For work covered by `.scratch/release-1-domain-rules/issues/`, take any ticket whose blockers are done; this replaces the one-EPIC-at-a-time rule there. For everything else, work on one EPIC at a time, in backlog order (§11).
- Write the acceptance test before the implementation, from the ticket or from §5.
- Do not add Redis, a message broker, WebSocket, CQRS, event sourcing or a new service without an ADR. §1.2 records why they were removed and when to reconsider.
- Do not override Boot-managed versions without an ADR, or downgrade silently.
- Traccar identifiers, units and payloads stay inside `integrations`.
- Never log coordinates, tokens or raw payloads. Audit records never contain coordinates.
- Never edit a Flyway migration that has been applied. Each one must leave the database usable by the previous version, so remove a column one release after the code stops using it.
- If the specification is ambiguous or wrong, stop and ask.

## Agent skills

The project root is this folder (`utp/`), even if git reports a parent directory as the repo root.

### Issue tracker

Issues and PRDs are local markdown files under `.scratch/<feature-slug>/`. See `docs/agents/issue-tracker.md`.

### Triage labels

The five default role names, recorded on each issue's `Status:` line. See `docs/agents/triage-labels.md`.

### Domain docs

Single-context: `CONTEXT.md` and `docs/adr/` at the project root. See `docs/agents/domain.md`.
