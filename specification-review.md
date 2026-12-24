# UTP specification 1.1.0: review and proposed changes

**Date:** 2026-12-23
**Reviewed:** `specification.md` 1.1.0 (not modified)
**Verdict:** The direction is right: modular monolith, PostgreSQL + PostGIS, Keycloak, Traccar behind an adapter. Do not start EPIC-001 yet. Items B1 to B6 change the baseline, the schema or the MVP, and are cheap now and expensive later.

Section numbers (§) refer to the specification.

---

## 1. Blocking changes

### B1. Spring Boot 3.5 no longer gets open-source patches (§1.1, §2.1, ADR-003, ADR-004, §14, §17)

Boot 3.5.16, the version pinned in §2.1, is the [last open-source release of the 3.5 line](https://spring.io/blog/2026/06/25/spring-boot-3-5-16-available-now/). A new product holding location data would start on a framework with no free security fixes. §2.1 also pins Modulith 1.4.0, although the same section asks for the latest patch.

| Option | Open-source support ends | Assessment |
|---|---|---|
| 3.5.x + Modulith 1.4.x | 2026-06-30 (ended) | Only viable with paid support |
| 4.0.x + Modulith 2.0.x | 2026-12-31 | Expires next week |
| 4.1.x + Modulith 2.1.x | 2027-07-31 | Fallback if a dependency blocks 4.2 |
| **4.2.x + Modulith 2.2.x** | **2027-12-31** | **Recommended** |

Dates: [endoflife.date](https://endoflife.date/spring-boot). Releases: [Boot 4.2.0](https://spring.io/blog/2026/11/19/spring-boot-4-2-0-available-now/), [Modulith 2.2](https://spring.io/blog/2026/11/19/spring-modulith-2-2-ga-2-1-3-and-2-0-10-released/).

ADR-003's "lower migration risk" argument applies to existing code. There is none here, so 3.5 only guarantees a major migration later.

**Consequences:** Jackson 3, Hibernate 7, JUnit 6 (§1.1 says JUnit 5) and Testcontainers 2. Add a rule: move to each new Boot minor before the current one leaves open-source support.

**Risk:** a third-party library may not support Boot 4.2 yet. Make a dependency spike the first task of EPIC-001, with 4.1.x as the fallback.

### B2. The `position` table cannot be partitioned as written (§6)

§6 says storage "must support time partitioning". I converted the DDL to `PARTITION BY RANGE (recorded_at)` and PostgreSQL rejected both keys:

```text
ERROR: unique constraint on partitioned table must include all partitioning columns
DETAIL: PRIMARY KEY constraint on table lacks column "recorded_at"
```

The unique index on `(source_id, event_id)`, which provides idempotency, fails the same way. Retrofitting this means changing the key and rewriting the largest table.

Volume also makes partitioning a day-one decision. Measured with 2 million rows on PostgreSQL 16 / PostGIS 3.4:

| | Specification | Proposed (§2) |
|---|---:|---:|
| Bytes per position, with indexes | 478 | 407 |
| Bulk insert of 2 million rows | 57 s | 21 s |
| At 1,000 events/s: per day | 41 GB | 35 GB |
| At 1,000 events/s: per year | 15 TB | 13 TB |

Insert times are from one small machine, so treat them as a ratio, not a capacity figure. The per-day and per-year rows are extrapolated from bytes per position.

**Change:** partition from the first migration; make `recorded_at` part of the key; drop the surrogate UUID; drop the GiST index on history and keep it on `latest_position`. Add the history index back only if "who was in this area at time T" becomes a requirement.

### B3. Multi-tenancy, retention and event processing have titles but no decisions (§5)

15 ADRs are listed and only 3 are written. The missing ones include the hardest to reverse. Proposed decisions:

**ADR-012 Multi-tenancy:** shared schema, `organization_id` on every tenant table, enforced three times:
1. Application: tenant context taken from the validated token.
2. Database: row-level security with `FORCE`, an application role that does not own the tables, and the tenant set per transaction with `set_config('app.tenant_id', ?, true)`.
3. Integrity: composite foreign keys `(organization_id, entity_id)`, so a row cannot reference another tenant's entity.

Schema-per-tenant multiplies migrations and database-per-tenant multiplies operations. Offer a dedicated deployment to customers who need physical isolation; on-premises support already provides that path.

**ADR-006 Keycloak:** one realm using [Organizations](https://www.keycloak.org/2024/06/announcement-keycloak-organizations), Keycloak 26 or later. Keycloak authenticates and asserts membership; UTP owns permissions. Define how a user who belongs to several organizations selects the active one. Trackers must not be Keycloak users.

**ADR-013 Retention:** dropping partitions is cheap but affects all tenants, whereas FR-001 promises retention per organization. Use both: a platform maximum enforced by dropping partitions, and batched deletes for tenants with a shorter period. State how long deleted data survives in backups.

**ADR-014 Event processing:** do **not** publish a persistent Modulith event per position. The event publication registry stores a row per event and listener, which at least doubles writes on the hottest path. Persist the batch, evaluate rules on it, and publish events only for transitions (`GeofenceEntered`, `DeviceWentOffline`, `SosRaised`).

### B4. A device can choose which person or vehicle it reports for (§7, §8)

The REST body carries both `entityId` and `sourceId`; the MQTT topic carries only `sourceId`. If the server trusts `entityId`, one compromised tracker can forge positions for any entity in its tenant. §14 forbids trusting client-provided tenant identity, and the same must hold for the entity.

**Change:** remove `entityId` from ingestion. Resolve it from a time-bounded `source_assignment`, using `recorded_at`. This also fixes a gap in the ERD: when a tracker moves from vehicle A to B, late events from A are attributed correctly. Overlapping assignments are blocked by an exclusion constraint.

### B5. The MVP tracks people without any way to collect their position (§15)

People are in the MVP, but the Flutter app, their only listed source, is in Release 2. FR-002 sessions, consent and SOS depend on it. Conversely, "Audit and privacy controls" is mandatory in the MVP and **has no task in §13**: no audit, retention, export, erasure or consent work exists in the backlog.

**Recommendation:** make the MVP vehicles and devices only, through Traccar. It is the shortest route to something a customer can use, and it defers the highest legal and app-store risk. If people must be in the MVP, use the Traccar Client app as an interim source and accept that SOS and in-app consent are not covered.

### B6. "GDPR compliance" is one bullet, and is not the only law that may apply (§9)

If UTP is offered in Mozambique: parliament approved a personal data protection law in detail on 18 December 2026. The final vote, promulgation and publication are pending. [Reported content](https://ppc.land/mozambique-bill-treats-everyone-under-18-as-a-child-for-data-consent/), to be checked against the published text:

| Reported rule | Effect on UTP |
|---|---|
| In force 180 days after publication | Likely during development |
| Reaches processing abroad that monitors people in the country | Hosting elsewhere does not avoid it |
| Under-18s need parental or guardian consent | Guardian consent needed for tracking minors |
| Transfers require equivalent protection or authorization | Hosting region is a legal decision |
| Data protection officer for every entity | Customer onboarding item |
| Breach notice within 72 hours | Incident process and audit evidence |

**Change:** make the privacy section testable:
- Impact assessment before the first production tenant.
- Controller/processor roles and a processing agreement for each customer.
- Legal basis recorded per tracked person. Consent is often weak between employer and employee, so do not make it the only option.
- Tracking schedule, so an employee's vehicle is not tracked off duty.
- Every read of a person's history is audited: who, whom, which period, why. Never coordinates.
- Erasure covers history, latest position, exports, caches and Traccar's own database.

This is an engineering reading, not legal advice. Have counsel confirm it for each market.

---

## 2. Proposed core schema

Tested on PostgreSQL 16.16 / PostGIS 3.4.2. Confirmed: duplicates ignored, late events do not overwrite the latest position, cross-tenant references rejected, overlapping assignments rejected, no rows visible without a tenant, and tenant context cleared after each transaction.

```sql
CREATE EXTENSION IF NOT EXISTS postgis;
CREATE EXTENSION IF NOT EXISTS btree_gist;

-- tracked_entity and tracking_source each need UNIQUE (organization_id, id)

CREATE TABLE source_assignment (
    id              UUID PRIMARY KEY,
    organization_id UUID NOT NULL,
    source_id       UUID NOT NULL,
    entity_id       UUID NOT NULL,
    valid_during    TSTZRANGE NOT NULL,
    FOREIGN KEY (organization_id, source_id) REFERENCES tracking_source (organization_id, id),
    FOREIGN KEY (organization_id, entity_id) REFERENCES tracked_entity (organization_id, id),
    CONSTRAINT no_overlap EXCLUDE USING gist (source_id WITH =, valid_during WITH &&)
);

CREATE TABLE position (
    organization_id    UUID        NOT NULL,
    entity_id          UUID        NOT NULL,
    source_id          UUID        NOT NULL,
    event_id           VARCHAR(64) NOT NULL,
    recorded_at        TIMESTAMPTZ NOT NULL,
    received_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    location           GEOGRAPHY(Point, 4326) NOT NULL,
    accuracy_meters    REAL     CHECK (accuracy_meters >= 0),
    speed_kmh          REAL     CHECK (speed_kmh >= 0),
    heading            REAL     CHECK (heading >= 0 AND heading < 360),
    altitude_meters    REAL,
    battery_percentage SMALLINT CHECK (battery_percentage BETWEEN 0 AND 100),
    ignition           BOOLEAN,
    odometer_meters    BIGINT,
    attributes         JSONB,
    PRIMARY KEY (source_id, recorded_at, event_id)
) PARTITION BY RANGE (recorded_at);

CREATE INDEX idx_position_entity_time ON position (entity_id, recorded_at DESC);

CREATE TABLE latest_position (
    entity_id       UUID PRIMARY KEY,
    organization_id UUID NOT NULL,
    source_id       UUID NOT NULL,
    event_id        VARCHAR(64) NOT NULL,
    recorded_at     TIMESTAMPTZ NOT NULL,
    received_at     TIMESTAMPTZ NOT NULL,
    location        GEOGRAPHY(Point, 4326) NOT NULL,
    speed_kmh       REAL,
    heading         REAL,
    FOREIGN KEY (organization_id, entity_id) REFERENCES tracked_entity (organization_id, id)
);
CREATE INDEX idx_latest_position_location ON latest_position USING GIST (location);

-- Repeat for every tenant table. The application role must not own the tables.
ALTER TABLE position ENABLE ROW LEVEL SECURITY;
ALTER TABLE position FORCE ROW LEVEL SECURITY;
CREATE POLICY tenant_isolation ON position
    USING      (organization_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
    WITH CHECK (organization_id = nullif(current_setting('app.tenant_id', true), '')::uuid);
```

Ingestion, in one transaction:

```sql
INSERT INTO position (...) VALUES (...) ON CONFLICT DO NOTHING;

INSERT INTO latest_position (...) VALUES (...)
ON CONFLICT (entity_id) DO UPDATE SET ...
WHERE latest_position.recorded_at < EXCLUDED.recorded_at;
```

Rules that go with it:

- **Idempotency contract:** a retry must resend the same `eventId` **and** `recordedAt`. The same `eventId` with a different time is stored as a new position; count it as a client-defect metric.
- **Partitions:** daily at the 1,000 events/s target; monthly is enough below about 100 events/s. Create them ahead of time and alert if the next one is missing, because inserts fail without it.
- **Time window:** reject `recordedAt` more than 5 minutes in the future. Quarantine events older than the accepted window.
- **Access:** grant the application role rights on the parent only. Row-level security on the parent does not protect a partition queried directly.
- **Writes:** use JDBC batches for ingestion. Hibernate is fine for the registry modules, not for this path.

---

## 3. Important changes

| # | Where | Problem | Change |
|---|---|---|---|
| I1 | §8 | [Traccar forwarding](https://www.traccar.org/forward/) has retries off by default. Enabled, it defaults to 10 attempts and 100 queued positions. A short UTP outage loses data. | Enable retries, raise the limits, and add a reconciliation job that re-reads the gap from Traccar. Use Traccar's position ID as `eventId`. |
| I2 | §1.4 | EMQX 5.9+ uses BSL 1.1. Its [FAQ](https://www.emqx.com/en/content/license-faq) restricts hosting it for, or embedding it in products sold to, third parties. UTP is sold on-premises. | Choose Mosquitto. Remove EMQX or budget a commercial license. |
| I3 | §4, §12 | `apps/gps-gateway` is a second deployable with no definition; C2 shows a "Traccar Adapter" container. | Keep the adapter in the `integrations` module and remove `gps-gateway`. |
| I4 | §4 C3 | `AUDIT --> TRACKING` is reversed. Offline, overspeed and low-battery alerts have no path to Alerts. | Modules publish events; Alerts and Audit subscribe. Notification delivery needs an owner: put it in Alerts. |
| I5 | §1.2 | MapLibre renders maps but supplies no tiles. On-premises sites may have no internet. | Add an ADR for tiles: hosted provider in the cloud, self-hosted PMTiles on-premises. |
| I6 | §1.1, §4 | Redis has no stated purpose. | Remove from the MVP; `latest_position` covers reads. Reintroduce with a second backend instance. |
| I7 | §7 | WebSocket has no contract: authentication, subscriptions, reconnection and revocation are undefined. | Single-use ticket for the handshake; authorize each subscription; at most one update per entity per second; reload the snapshot on reconnect; close on permission loss. |
| I8 | §3.4, §7 | Geofencing has no defined behaviour for GPS noise or late events. Vehicles near a boundary will generate alert storms. | Keep state per entity and geofence. Change state after N consecutive fixes, ignore poor accuracy, and record late transitions without alerting. |
| I9 | §1.3 | Background location is the main mobile risk. [Google Play approval](https://support.google.com/googleplay/android-developer/answer/9799150) is required and iOS limits relaunch after termination. | Run a device spike before EPIC-005, comparing Geolocator with a dedicated background plugin. Decide on evidence. |
| I10 | §11 | 99.9% (about 43 minutes per month) conflicts with single-node Docker Compose; high availability is in Release 3. | MVP: 99.5% for the cloud, no commitment on-premises. State recovery objectives. |
| I11 | §11 | Targets omit latency. 1,000 events/s equals 30,000 entities reporting every 30 s. | Add p95 receipt-to-dashboard under 2 s and p95 24-hour history under 500 ms. Confirm the fleet size. |
| I12 | §3, §13 | "Hybrid" is never defined. Two-way synchronization is a project of its own. | Define it as one-way, on-premises to cloud, through an outbox. Otherwise drop it. |

### API and permission gaps (§7, §9)

- **Missing endpoints:** people, vehicles, devices, sources and assignments; geofence read/update/delete; alert acknowledge/resolve; users and permissions; audit; exports; erasure requests; device credential rotation and revocation.
- **Missing permissions:** `positions:ingest` (device identities only), `alerts:manage`, `geofence:read`, `geofence:delete`, `users:manage`, `reports:export`, `privacy:manage`. Creating or listing all organizations needs a platform-level role, separate from tenant roles.
- **RBAC is not enough:** `tracking:read_history` says what, not whose. Scope it with `TrackingPermission` by entity or group, plus an expiry for temporary sharing.
- **Payload:** `heading` is in the table but not the request; `batteryPercentage` is in the request but not the table. Batch ingestion needs a maximum size and a result per item.
- **Device authentication:** define it for REST as well as MQTT. Use one revocable credential per source, stored hashed.

### Document hygiene

- The version baseline is repeated in §1, §2, §5, §14 and §17. Keep it in one place, or the next upgrade will leave contradictions.
- §17 points to `docs/architecture/ENGINEERING-SPECIFICATION.md`; the file is `specification.md`.
- §16 uses `mvn`; the rules require `./mvnw`.
- Functional requirements have no acceptance criteria. Add Given/When/Then for ingestion, isolation, geofence transitions and retention first.

---

## 4. Proposed release plan

| Release | Scope | Exit criterion |
|---|---|---|
| **0. Foundation** | EPIC-001 on Boot 4.2, CI, tenancy and row-level security, ADRs 006, 012, 013, 014 | Isolation tests pass with the application filter disabled |
| **1. Fleet MVP** | Vehicles, devices, Traccar, history, live map, circular and polygon geofences, basic alerts, audit, retention, export, backup **and tested restore** | A pilot fleet runs, and a UTP outage loses no positions |
| **2. People** | Flutter app, consent, sessions, sharing, SOS, offline queue, erasure workflow | Impact assessment done, store approval obtained |
| **3. Enterprise** | MQTT, advanced reports, high availability, one-way hybrid sync, on-premises installer | Driven by a signed customer |

Backlog edits:

- **Add to EPIC-001:** dependency compatibility spike; partition management.
- **Add to EPIC-002:** row-level security; platform-level role.
- **Add to EPIC-003:** source assignments; device credentials; ingestion quarantine.
- **New EPIC, Privacy and Audit (Release 1):** access audit, retention job, export, erasure, legal-basis record.
- **Split EPIC-006:** Traccar and vehicles in Release 1; MQTT (TASK-045) in Release 3.
- **Move from EPIC-009 to Release 1:** TASK-060, 061, 062 and 065 (images, backup, restore, monitoring).

---

## 5. Decisions needed from you

1. **MVP scope:** vehicles and devices only? *Recommended: yes.*
2. **First market:** Mozambique, Portugal or both? This decides hosting region, legal work and map tiles.
3. **Expected scale for the first year:** entities and reporting interval. 1,000 events/s may be far more than the first customers need.
4. **On-premises:** is there a customer asking for it? If not, move it out of the first two releases.
