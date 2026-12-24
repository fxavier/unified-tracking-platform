# UNIFIED TRACKING PLATFORM (UTP)
## Engineering Specification

**Version:** 1.2.0
**Status:** Approved 2026-12-23. EPIC-001 in progress
**Date:** 2026-12-23
**Replaces:** `specification.md` 1.1.0
**Rationale for the changes:** `specification-review.md`

---

# 1. DECISIONS AND SCOPE

## 1.1 Confirmed inputs

| Topic | Decision |
|---|---|
| MVP | Vehicles and devices, through Traccar |
| First market | Mozambique |
| First-year scale | 20 tracked entities |
| On-premises | No customer demand; moved to Release 3 |
| Operating companies | One in Mozambique and one in Portugal, see §8.4 |
| Customers | Several, so multi-tenancy stays |
| Pilot tracker | Teltonika FMC130, see ADR-019 |

## 1.2 What 20 entities means

| Reporting interval | Events/s | Positions/year | Storage/year |
|---|---:|---:|---:|
| 30 s | 0.7 | 21 million | 7 GB |
| 10 s | 2 | 63 million | 21 GB |

Storage is extrapolated from 341 bytes per position, indexes included, measured on 4 million rows. A 24-hour history for one vehicle (8,640 points) took 6 ms to read.

Version 1.1.0 was sized for 1,000 events/s, at least 500 times the real load. This version removes what that target justified:

| Removed from the MVP | Replaced by | Reintroduce when |
|---|---|---|
| Table partitioning | Plain table with a partition-ready key | About 100 million positions, or retention deletes disturb traffic |
| Redis | `latest_position` table | A second backend instance is needed |
| WebSocket | Polling every 5 s | More than 100 concurrent viewers, or updates faster than 5 s are required |
| MQTT, EMQX, `gps-gateway` | Traccar over HTTP | A customer has MQTT devices |
| Kubernetes | Docker Compose on one VM | High availability is contracted |

`specification-review.md` recommended partitioning from the first migration. That advice assumed 1,000 events/s and is superseded here. The key still contains `recorded_at`, so the existing table can later be attached as a partition without rewriting it. This was tested.

## 1.3 Build or adopt

Traccar already provides a live map, geofences, notifications, trip reports and user permissions. For 20 vehicles it could serve a customer today. UTP is justified only by what Traccar does not own: tenant isolation in the database, access auditing, privacy workflows, the product's own brand and Portuguese experience, and later integration with other systems.

**Therefore:** run the pilot vehicles on Traccar's own interface from the first week. This validates hardware, SIM coverage and customer demand before UTP is finished, and the same Traccar instance later feeds UTP.

## 1.4 Releases

| Release | Scope | Exit criterion |
|---|---|---|
| **0. Foundation** | Repository, CI, tenancy, identity, infrastructure | Isolation tests pass with application filters disabled |
| **1. Fleet MVP** | Vehicles, devices, Traccar, live map, history, trips, geofences, alerts, audit, retention, export, erasure | 20 entities run for 30 days; a 1-hour UTP outage loses no positions |
| **2. People** | Drivers, Flutter app, consent, sessions, sharing, SOS | Impact assessment done; store approval obtained |
| **3. Enterprise** | On-premises, MQTT, high availability, advanced analytics | A signed customer requires it |

---

# 2. TECHNOLOGY BASELINE

This is the only place where versions are defined. Other sections must not repeat them.

| Component | Version | Notes |
|---|---|---|
| Java | 25 LTS (Temurin) | |
| Spring Boot | 4.2.x | Open-source support until December 2027. Fallback: 4.1.x |
| Spring Modulith | 2.2.x | Through its BOM |
| Maven | 3.9.x | Wrapper only |
| PostgreSQL / PostGIS | 18 / 3.6 | Both offered by Amazon RDS |
| Keycloak | 26.8.x | Current patch at every release; 26.8.3 and 26.8.4 fixed security issues |
| Traccar | 6.16.x | |
| Persistence | Spring Data JPA for registries; `JdbcClient` and JDBC batches for positions | |
| Mapping | MapStruct; records for DTOs | Lombok not used: records cover the need and remove an annotation-processor risk |
| Tests | JUnit, Testcontainers, Spring Modulith | Boot-managed |
| Web | React, TypeScript, Vite, Tailwind CSS, shadcn/ui, TanStack Query, React Hook Form, Zod, MapLibre GL | Redux Toolkit removed: server state covers the MVP |
| Map tiles | Protomaps PMTiles extract of Mozambique on S3 | |
| Infrastructure | AWS, Terraform, Docker Compose, Caddy | |

**Rules**

1. Pin exact versions. No SNAPSHOT or milestone dependencies.
2. Do not override Boot-managed versions without an ADR.
3. Move to the next Boot minor before the current one leaves open-source support.
4. The first task (TASK-068) proves that every library works on this baseline. If one blocks 4.2, use 4.1 and record it in ADR-003.

---

# 3. ARCHITECTURE

## 3.1 Containers

```mermaid
flowchart LR
    T[GPS trackers] -->|Teltonika protocol over TLS| P[TLS proxy]
    P --> TR[Traccar]
    TR -->|HTTP JSON, private network| API[UTP backend]
    API -->|reconciliation| TR
    U[Browser] -->|HTTPS| C[Caddy]
    C --> WEB[React app]
    C --> API
    C --> KC[Keycloak]
    U -->|PMTiles| S3[(S3)]
    API --> DB[(PostgreSQL + PostGIS)]
    KC --> DB
    TR --> DB
    API --> S3
```

One VM runs Caddy, the tracker TLS proxy, the backend, Keycloak and Traccar. PostgreSQL is managed (RDS), with a separate database and user for each of UTP, Keycloak and Traccar.

## 3.2 Modules

| Module | Owns |
|---|---|
| `organization` | Organizations, members, permissions, tenant context |
| `fleet` | Tracked entities, vehicles, devices, sources, assignments |
| `tracking` | Ingestion, positions, latest position, history, quarantine |
| `geofencing` | Zones, per-entity state, transitions |
| `alerts` | Rules, alert lifecycle, notification delivery |
| `reporting` | Trips, distance, exports |
| `audit` | Access and change history, retention, erasure |
| `integrations` | Traccar adapter |

```mermaid
flowchart LR
    integrations --> tracking
    tracking --> fleet
    geofencing --> tracking
    reporting --> tracking
    tracking -. DeviceWentOffline, OverspeedDetected .-> alerts
    geofencing -. GeofenceEntered, GeofenceExited .-> alerts
```

Solid arrows are API calls between modules; dotted arrows are events. `tracking` defines a `PositionBatchProcessor` interface that `geofencing` implements, so geofences are evaluated in the ingestion transaction without `tracking` depending on `geofencing`. Every module may use the tenant context from `organization` and the recording API of `audit`.

Traccar identifiers, units and payloads must not appear outside `integrations`.

## 3.3 Ingestion flow

For each batch, in one transaction:

1. Resolve `(provider, external_id)` in `source_directory` to a source and organization. Unknown source: count and discard, without storing coordinates.
2. Set the tenant for the transaction.
3. Validate coordinates, time window and ranges.
4. Resolve the entity from `source_assignment` at `recorded_at`. No assignment: quarantine.
5. Insert positions with `ON CONFLICT DO NOTHING`. Only rows actually inserted continue.
6. Update `latest_position` only if the new position is more recent. This row lock also serializes concurrent batches for the entity.
7. Evaluate geofences and overspeed; publish events for transitions only.

Return success only after commit. Traccar retries on failure.

**Traccar mapping**

| UTP | Traccar | Conversion |
|---|---|---|
| `external_id` | `device.uniqueId` | None |
| `event_id` | `position.id` | Prefix `traccar:` |
| `recorded_at` | `position.fixTime` | None |
| `speed_kmh` | `position.speed` | **Knots to km/h: multiply by 1.852** |
| `heading` | `position.course` | 360 becomes 0 |
| `battery_percentage`, `ignition`, `odometer_meters` | `position.attributes` | When the device supplies them |

Verify this mapping against a captured payload from the real tracker model (TASK-047).

---

# 4. ARCHITECTURAL DECISIONS

| ADR | Decision | Status |
|---|---|---|
| 001 | Modular monolith | Accepted |
| 002 | Java 25 LTS | Accepted |
| 003 | Spring Boot 4.2 | Accepted 2026-12-24 after TASK-068, replaces 3.5 |
| 004 | Spring Modulith 2.2 | Accepted 2026-12-24 after TASK-068, replaces 1.4 |
| 005 | PostgreSQL + PostGIS | Accepted |
| 006 | Keycloak with Organizations | Proposed |
| 007 | React + TypeScript | Accepted |
| 008 | Flutter | Deferred to Release 2 |
| 009 | MQTT | Deferred to Release 3; Mosquitto, not EMQX |
| 010 | Traccar behind an adapter | Accepted |
| 011 | Cloud only until Release 3 | Proposed, replaces cloud + on-premises + hybrid |
| 012 | Shared-schema multi-tenancy with row-level security | Proposed |
| 013 | Retention per organization | Proposed |
| 014 | Events for transitions, not positions | Proposed |
| 015 | Privacy and security by design | Accepted, see §8 |
| 016 | Self-hosted map tiles | Proposed |
| 017 | Polling for live updates | Proposed |
| 018 | AWS eu-west-1 | Proposed, pending legal confirmation |
| 019 | Teltonika FMC130; Vodacom first, Movitel compared in the pilot | Proposed, pending pilot |

## ADR-006: Keycloak with Organizations

**Decision:** one realm; one Keycloak Organization per customer. Keycloak authenticates and asserts membership. UTP stores permissions.

**Reasons:** a realm per customer multiplies configuration. Permissions in UTP can change without waiting for a token to expire, and can be scoped to entities.

**Consequences:**
- `organization.id` equals the Keycloak organization ID.
- The backend accepts an organization only if it appears in the token's organization claim. A user with several organizations selects one, sent in the `X-Organization-Id` header and checked against the claim.
- Trackers are never Keycloak users.

**Alternative rejected:** permissions as Keycloak roles. They cannot express "this user sees only these five vehicles".

## ADR-012: Multi-tenancy

**Decision:** shared schema with `organization_id` on every tenant table, enforced by the application, by row-level security, and by composite foreign keys.

**Consequences:**
- The application role does not own tables and has no `BYPASSRLS`.
- The tenant is set per transaction with `set_config('app.tenant_id', ?, true)`, so it cannot leak through the connection pool. Without a tenant, queries return nothing.
- `source_directory` has no row-level security, because it is read before the tenant is known. It holds only identifiers and must never hold personal data or positions.
- Scheduled jobs loop over organizations, one transaction each.

**Alternatives rejected:** schema per tenant (migrations multiply); database per tenant (operations multiply).

## ADR-013: Retention

**Decision:** each organization sets a retention period between 30 and 365 days, default 90. A nightly job deletes expired positions in batches.

**Consequences:**
- Deleted data remains in backups for up to 14 days. The customer contract must say so.
- Traccar keeps positions for 14 days, enough for reconciliation. Its copy is included in erasure.
- Trips, geofence events and alerts follow the same period. Audit records are kept for 2 years.
- Quarantined positions contain coordinates, so they are deleted after 14 days. Erasure also covers them, by source and assignment period.
- Mozambique's cybersecurity law reportedly requires at least 1 year of *traffic data* retention. Counsel must confirm whether it applies to UTP and that it does not extend to location history.

## ADR-014: Event processing

**Decision:** positions are processed synchronously in the ingestion transaction. Modulith events are published only for transitions, with the event publication registry, so an alert survives a crash after commit.

**Reasons:** the registry stores a row per event and listener. One event per position would at least double writes and add nothing.

**Consequences:** listeners must be idempotent. Incomplete publications are retried and monitored.

## ADR-016: Map tiles

**Decision:** extract Mozambique from the Protomaps build of OpenStreetMap into one PMTiles file on S3, read by MapLibre. Show OpenStreetMap attribution. Refresh quarterly.

**Reasons:** no usage fee and no third party receives customers' map views. OpenStreetMap's own tile servers do not permit heavy use.

**Risk:** rural coverage may be thin. Check the pilot routes before committing; the fallback is a commercial provider, since MapLibre works with both.

## ADR-017: Live updates by polling

**Decision:** the dashboard requests changed positions every 5 seconds and pauses when the tab is hidden.

**Reasons:** trackers report every 10 to 30 seconds, so the delay is not noticeable. Polling uses normal authentication, applies permission changes immediately and recovers by itself on unstable connections.

## ADR-018: Hosting region

**Decision:** AWS eu-west-1 (Ireland).

**Reasons:** GDPR is the strongest available argument for the "equivalent protection" that the Mozambican law requires for transfers, and GDPR already applies to the Portuguese company.

**Alternative:** af-south-1 (Cape Town), closer to users. Latency is not critical at a 5-second refresh.

**Condition:** no production data until counsel confirms the transfer basis. Region is a Terraform variable, so changing it before launch is cheap.

## ADR-019: Tracker and SIM operator

**Decision:** Teltonika FMC130, variant **ME1 or ME3**. Vodacom as the first operator, with Movitel compared in the pilot.

**Reasons for the FMC130**

| Need | FMC130 | Mozambique |
|---|---|---|
| 4G bands | B1, B3, B7, B8, B20 | B3, B7, B20 |
| 2G fallback | 850, 900, 1800, 1900 MHz | 900, 1800 MHz |
| Cars and trucks | 10 to 30 V | 12 V and 24 V vehicles |
| Coverage gaps | Stores up to 422,400 records | Long stretches without network |
| Ignition | Digital inputs | Required by the offline and trip rules |
| Encryption | TLS 1.2 | Required by §8.1 |
| Traccar | Users report it working, port 5027 | |

**Reasons for the operators:** Vodacom had about 52% of subscriptions in 2025, led the regulator's 2025 data-speed results, and offers a SIM management portal. Movitel has more than half of its sites in rural areas, so it may win on some routes. Published coverage is by population, not by road, so only the pilot can decide.

**Alternatives**
- **FMC920:** similar price, fewer inputs. Acceptable for cars that need position and ignition only.
- **FMC150:** reads fuel and mileage from the vehicle's CAN bus, at a higher price. Use when a customer pays for fuel monitoring.
- **2G-only models (FMB series):** rejected; a small saving in exchange for dependence on 2G.
- **Unbranded trackers:** rejected; uncertain protocol, firmware and type approval.

**Before ordering**
1. State the ME1 or ME3 variant on the order. Other variants use different bands.
2. Ask the distributor for the INCM type-approval certificate. Approval is mandatory in Mozambique.
3. Check heat. The datasheet limits operation with the internal battery to 40 °C, which a parked vehicle can exceed. Avoid the dashboard and ask Teltonika about long-term use.
4. Confirm with each operator: SIM registration by the Mozambican company, private APN, and data price.

**Pilot (TASK-075):** 4 trackers in 2 vehicles for 2 weeks. Each vehicle carries one tracker on Vodacom and one on Movitel, so both networks are measured on the same roads. Choose the operator with the shorter reporting gaps on customer routes. Confirm that stored positions arrive after a gap and that ignition is correct.

---

# 5. FUNCTIONAL REQUIREMENTS: RELEASE 1

**FR-001 Organizations and users**
- A platform administrator creates organizations. An organization administrator manages members and permissions.
- *Given* a user of organization A, *when* they request any resource of B by ID, *then* the response is 404 and the attempt is audited.
- *Given* a user limited to five vehicles, *when* they open the map, *then* only those five appear, in every endpoint and export.

**FR-002 Fleet**
- Register vehicles, devices and sources; assign a source to an entity for a period.
- *Given* a tracker moved from vehicle A to B at 12:00, *when* a position recorded at 11:50 arrives at 12:10, *then* it belongs to A.
- *Given* an active assignment, *when* an overlapping one is created for the same source, *then* it is rejected with 409.

**FR-003 Position ingestion**
- *Given* the same position received twice, *then* it is stored once and raises no second alert.
- *Given* an older position arriving late, *then* it is stored in history and the latest position does not change.
- *Given* a position more than 5 minutes in the future or more than 30 days old, *then* it is quarantined with a reason.
- *Given* UTP is down for 1 hour, *when* it returns, *then* every position received by Traccar is in UTP within 15 minutes.

**FR-004 Live map and history**
- Show last position, its age, speed, heading, and ignition and battery when supplied.
- Show stale positions as stale. Never present an old position as current.
- History queries cover at most 7 days per request.

**FR-005 Geofences**
- Circles are stored as a centre and radius; polygons as geometry.
- A transition requires 2 consecutive positions on the new side. Positions with accuracy worse than 100 m are ignored.
- The first evaluation sets the state silently.
- Late positions do not change the current state or raise alerts.

**FR-006 Alerts**
- Types: geofence entry, geofence exit, device offline, overspeed, low battery.
- Lifecycle: open, acknowledged, resolved. Only one unresolved alert per entity, type and geofence.
- Offline threshold: 30 minutes with ignition on; 24 hours with ignition off or unknown, because parked trackers sleep.
- Delivery: in the application and by email. SMS and WhatsApp need a cost and provider decision.

**FR-007 Reports**
- Trips, distance travelled and position history, exported as CSV. PDF is deferred.
- A trip starts at movement above 5 km/h for 2 minutes and ends after 5 minutes stationary. Values are configurable and must be calibrated in the pilot.
- Distance uses the odometer when available; otherwise the sum between valid positions, labelled as an estimate.

**FR-008 Audit and privacy**
- Every read of history or export records who, which entity, which period and the stated purpose. It never records coordinates.
- Administrators can export and erase the data of an entity.
- *Given* an erasure request, *when* it completes, *then* no position, trip, event or export of that entity remains in UTP or Traccar, and the erasure itself is audited.

**Non-functional**

| Metric | Release 1 target |
|---|---|
| Sustained ingestion | 10 events/s (5 times the expected peak) |
| Traccar receipt to dashboard, p95 | Under 10 s |
| 24-hour history API, p95 | Under 500 ms |
| Capacity test | 100 entities, 20 concurrent users |
| Availability | 99.5% monthly, about 3.6 hours of downtime |
| Recovery | Data loss up to 15 minutes; restoration within 4 hours |
| Interface | Portuguese; times in Africa/Maputo; usable on a phone browser and slow connections |

---

# 6. DATABASE

All changes use Flyway. The DDL below is the target for Release 1; split it into migrations by module. It was run on PostgreSQL 16 / PostGIS 3.4, including the isolation, assignment, duplicate-alert and erasure rules. Repeat those checks in CI on PostgreSQL 18.

```sql
CREATE EXTENSION IF NOT EXISTS postgis;
CREATE EXTENSION IF NOT EXISTS btree_gist;

-- ---------- organization ----------
CREATE TABLE organization (
    id             UUID PRIMARY KEY,
    name           VARCHAR(200) NOT NULL,
    retention_days INTEGER NOT NULL DEFAULT 90 CHECK (retention_days BETWEEN 30 AND 365),
    status         VARCHAR(20) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'SUSPENDED')),
    created_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE member (
    organization_id  UUID NOT NULL REFERENCES organization (id),
    user_id          UUID NOT NULL,
    role             VARCHAR(20) NOT NULL CHECK (role IN ('ADMIN', 'MANAGER', 'OPERATOR', 'VIEWER')),
    all_entities     BOOLEAN NOT NULL DEFAULT false,
    PRIMARY KEY (organization_id, user_id)
);

-- ---------- fleet ----------
CREATE TABLE tracked_entity (
    id              UUID PRIMARY KEY,
    organization_id UUID NOT NULL REFERENCES organization (id),
    type            VARCHAR(20) NOT NULL CHECK (type IN ('VEHICLE', 'DEVICE')),
    name            VARCHAR(120) NOT NULL,
    status          VARCHAR(20) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'ARCHIVED')),
    speed_limit_kmh REAL CHECK (speed_limit_kmh > 0),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (organization_id, id)
);

CREATE TABLE vehicle_details (
    entity_id       UUID PRIMARY KEY,
    organization_id UUID NOT NULL,
    plate           VARCHAR(20) NOT NULL,
    make            VARCHAR(60),
    model           VARCHAR(60),
    UNIQUE (organization_id, plate),
    FOREIGN KEY (organization_id, entity_id) REFERENCES tracked_entity (organization_id, id) ON DELETE CASCADE
);

-- Members with all_entities = false see only the entities listed here.
CREATE TABLE member_entity_access (
    organization_id UUID NOT NULL,
    user_id         UUID NOT NULL,
    entity_id       UUID NOT NULL,
    expires_at      TIMESTAMPTZ,
    PRIMARY KEY (organization_id, user_id, entity_id),
    FOREIGN KEY (organization_id, user_id) REFERENCES member (organization_id, user_id) ON DELETE CASCADE,
    FOREIGN KEY (organization_id, entity_id) REFERENCES tracked_entity (organization_id, id) ON DELETE CASCADE
);

CREATE TABLE tracking_source (
    id              UUID PRIMARY KEY,
    organization_id UUID NOT NULL REFERENCES organization (id),
    status          VARCHAR(20) NOT NULL DEFAULT 'ACTIVE' CHECK (status IN ('ACTIVE', 'REVOKED')),
    model           VARCHAR(80),
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (organization_id, id)
);

-- Read before the tenant is known, so it has no row-level security. Identifiers only.
CREATE TABLE source_directory (
    provider        VARCHAR(20) NOT NULL,
    external_id     VARCHAR(64) NOT NULL,
    organization_id UUID NOT NULL,
    source_id       UUID NOT NULL,
    PRIMARY KEY (provider, external_id),
    FOREIGN KEY (organization_id, source_id) REFERENCES tracking_source (organization_id, id) ON DELETE CASCADE
);

CREATE TABLE source_assignment (
    id              UUID PRIMARY KEY,
    organization_id UUID NOT NULL,
    source_id       UUID NOT NULL,
    entity_id       UUID NOT NULL,
    valid_during    TSTZRANGE NOT NULL CHECK (NOT isempty(valid_during)),
    FOREIGN KEY (organization_id, source_id) REFERENCES tracking_source (organization_id, id),
    FOREIGN KEY (organization_id, entity_id) REFERENCES tracked_entity (organization_id, id) ON DELETE CASCADE,
    CONSTRAINT source_assignment_no_overlap
        EXCLUDE USING gist (source_id WITH =, valid_during WITH &&)
);

-- ---------- tracking ----------
-- No foreign key to tracked_entity: erasure deletes positions explicitly and in batches.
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
    odometer_meters    BIGINT   CHECK (odometer_meters >= 0),
    PRIMARY KEY (source_id, recorded_at, event_id)
);
CREATE INDEX idx_position_entity_time ON position (entity_id, recorded_at DESC);

CREATE TABLE latest_position (
    entity_id          UUID PRIMARY KEY,
    organization_id    UUID NOT NULL,
    source_id          UUID NOT NULL,
    recorded_at        TIMESTAMPTZ NOT NULL,
    received_at        TIMESTAMPTZ NOT NULL,
    updated_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    location           GEOGRAPHY(Point, 4326) NOT NULL,
    accuracy_meters    REAL,
    speed_kmh          REAL,
    heading            REAL,
    battery_percentage SMALLINT,
    ignition           BOOLEAN,
    FOREIGN KEY (organization_id, entity_id) REFERENCES tracked_entity (organization_id, id) ON DELETE CASCADE
);

CREATE TABLE position_quarantine (
    id              UUID PRIMARY KEY,
    organization_id UUID NOT NULL REFERENCES organization (id),
    source_id       UUID NOT NULL,
    event_id        VARCHAR(64) NOT NULL,
    reason          VARCHAR(40) NOT NULL,
    payload         JSONB NOT NULL,
    received_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (source_id, event_id, reason)
);

-- ---------- geofencing ----------
CREATE TABLE geofence (
    id              UUID PRIMARY KEY,
    organization_id UUID NOT NULL REFERENCES organization (id),
    name            VARCHAR(120) NOT NULL,
    center          GEOGRAPHY(Point, 4326),
    radius_meters   REAL CHECK (radius_meters BETWEEN 50 AND 100000),
    area            GEOGRAPHY(Polygon, 4326),
    active          BOOLEAN NOT NULL DEFAULT true,
    UNIQUE (organization_id, id),
    CHECK ((center IS NOT NULL AND radius_meters IS NOT NULL AND area IS NULL)
        OR (center IS NULL AND radius_meters IS NULL AND area IS NOT NULL))
);

CREATE TABLE geofence_entity (
    organization_id UUID NOT NULL,
    geofence_id     UUID NOT NULL,
    entity_id       UUID NOT NULL,
    inside          BOOLEAN,
    pending_count   SMALLINT NOT NULL DEFAULT 0,
    evaluated_at    TIMESTAMPTZ,
    PRIMARY KEY (geofence_id, entity_id),
    FOREIGN KEY (organization_id, geofence_id) REFERENCES geofence (organization_id, id) ON DELETE CASCADE,
    FOREIGN KEY (organization_id, entity_id) REFERENCES tracked_entity (organization_id, id) ON DELETE CASCADE
);

CREATE TABLE geofence_event (
    id              UUID PRIMARY KEY,
    organization_id UUID NOT NULL,
    geofence_id     UUID NOT NULL,
    entity_id       UUID NOT NULL,
    transition      VARCHAR(10) NOT NULL CHECK (transition IN ('ENTERED', 'EXITED')),
    occurred_at     TIMESTAMPTZ NOT NULL,
    UNIQUE (geofence_id, entity_id, occurred_at, transition),
    FOREIGN KEY (organization_id, geofence_id) REFERENCES geofence (organization_id, id) ON DELETE CASCADE,
    FOREIGN KEY (organization_id, entity_id) REFERENCES tracked_entity (organization_id, id) ON DELETE CASCADE
);

-- ---------- alerts ----------
CREATE TABLE alert (
    id              UUID PRIMARY KEY,
    organization_id UUID NOT NULL,
    entity_id       UUID NOT NULL,
    geofence_id     UUID,
    type            VARCHAR(20) NOT NULL
        CHECK (type IN ('GEOFENCE_ENTERED', 'GEOFENCE_EXITED', 'OFFLINE', 'OVERSPEED', 'LOW_BATTERY')),
    status          VARCHAR(20) NOT NULL DEFAULT 'OPEN' CHECK (status IN ('OPEN', 'ACKNOWLEDGED', 'RESOLVED')),
    occurred_at     TIMESTAMPTZ NOT NULL,
    acknowledged_by UUID,
    resolved_at     TIMESTAMPTZ,
    FOREIGN KEY (organization_id, entity_id) REFERENCES tracked_entity (organization_id, id) ON DELETE CASCADE,
    FOREIGN KEY (organization_id, geofence_id) REFERENCES geofence (organization_id, id) ON DELETE CASCADE
);
CREATE UNIQUE INDEX uq_alert_unresolved
    ON alert (entity_id, type, geofence_id) NULLS NOT DISTINCT WHERE status <> 'RESOLVED';

-- ---------- audit ----------
-- No foreign key to the entity: the record of an erasure must outlive the entity.
CREATE TABLE audit_event (
    id              UUID PRIMARY KEY,
    organization_id UUID NOT NULL REFERENCES organization (id),
    actor_id        UUID,
    action          VARCHAR(60) NOT NULL,
    entity_id       UUID,
    period          TSTZRANGE,
    purpose         VARCHAR(200),
    occurred_at     TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX idx_audit_event_time ON audit_event (organization_id, occurred_at DESC);

-- ---------- row-level security ----------
DO $$
DECLARE t TEXT;
BEGIN
    FOREACH t IN ARRAY ARRAY['member', 'tracked_entity', 'vehicle_details', 'member_entity_access',
        'tracking_source', 'source_assignment', 'position', 'latest_position', 'position_quarantine',
        'geofence', 'geofence_entity', 'geofence_event', 'alert', 'audit_event']
    LOOP
        EXECUTE format('ALTER TABLE %I ENABLE ROW LEVEL SECURITY', t);
        EXECUTE format('ALTER TABLE %I FORCE ROW LEVEL SECURITY', t);
        EXECUTE format($p$CREATE POLICY tenant_isolation ON %I
            USING (organization_id = nullif(current_setting('app.tenant_id', true), '')::uuid)
            WITH CHECK (organization_id = nullif(current_setting('app.tenant_id', true), '')::uuid)$p$, t);
    END LOOP;
END $$;
```

**Grants:** the application role gets `SELECT, INSERT, UPDATE, DELETE` on tenant tables, except `audit_event`: `SELECT, INSERT` only. A separate maintenance role deletes expired audit records. Flyway runs as the owner.

A CI test must fail if any table with an `organization_id` column lacks forced row-level security, `source_directory` excepted.

**Latest position:**

```sql
INSERT INTO latest_position (entity_id, organization_id, source_id, recorded_at, received_at, location)
VALUES (?, ?, ?, ?, ?, ?)
ON CONFLICT (entity_id) DO UPDATE SET
    source_id = EXCLUDED.source_id, recorded_at = EXCLUDED.recorded_at,
    received_at = EXCLUDED.received_at, location = EXCLUDED.location, updated_at = now()
WHERE latest_position.recorded_at < EXCLUDED.recorded_at;
```

Include every telemetry column in the real statement, otherwise old speed or battery values stay beside a new location.

---

# 7. API

Base path `/api/v1`. OpenAPI 3.1, RFC 9457 errors, UTC timestamps, cursor pagination.

| Method | Path | Permission |
|---|---|---|
| GET, POST | `/platform/organizations` | Platform administrator |
| GET, PATCH | `/organization` | `organization:read`, `organization:update` |
| GET, POST | `/members` | `members:manage` |
| PATCH, DELETE | `/members/{id}` | `members:manage` |
| GET, POST | `/entities` | `fleet:read`, `fleet:manage` |
| GET, PATCH | `/entities/{id}` | `fleet:read`, `fleet:manage` |
| GET, POST | `/sources` | `fleet:read`, `fleet:manage` |
| POST | `/sources/{id}/revoke` | `fleet:manage` |
| POST | `/sources/{id}/assignments` | `fleet:manage` |
| GET | `/tracking/latest?since={cursor}` | `tracking:read` |
| GET | `/tracking/entities/{id}/history?from&to&purpose` | `tracking:read_history` |
| GET, POST | `/geofences` | `geofence:read`, `geofence:manage` |
| PATCH, DELETE | `/geofences/{id}` | `geofence:manage` |
| GET | `/alerts` | `alerts:read` |
| POST | `/alerts/{id}/acknowledge`, `/alerts/{id}/resolve` | `alerts:manage` |
| GET | `/reports/trips` | `reports:read` |
| POST | `/exports` | `reports:export` |
| GET | `/audit-events` | `audit:read` |
| POST | `/entities/{id}/erasure` | `privacy:manage` |

Internal, reachable only on the private network: `POST /internal/ingest/traccar`.

| Role | Permissions |
|---|---|
| Admin | All organization permissions |
| Manager | Everything except `members:manage`, `organization:update`, `privacy:manage`, `audit:read` |
| Operator | `fleet:read`, `tracking:read`, `geofence:read`, `alerts:read`, `alerts:manage` |
| Viewer | `fleet:read`, `tracking:read` |

Permissions say what a user may do. `all_entities` and `member_entity_access` say to which entities. Both are checked on every request.

`since` uses `updated_at` with a 10-second overlap, so a transaction that commits late is not missed. The client replaces entities by ID, so repeated rows are harmless.

---

# 8. SECURITY AND PRIVACY

## 8.1 Security

- OIDC Authorization Code with PKCE. Access tokens last 5 minutes and are kept in memory only.
- Multi-factor authentication for platform and organization administrators.
- Keycloak's administration console and Traccar's interface are not public; access is through a private channel.
- Traccar authenticates to UTP with a shared secret from the secrets manager, on the private network.
- **Tracker identity is weak.** Most GPS protocols identify the device only by its IMEI, often without encryption, so positions can be forged by anyone who knows it. Disable automatic device registration in Traccar, accept only registered IMEIs, flag physically impossible movement, and prefer SIMs on a private APN when the operator offers it. The FMC130 supports TLS: terminate it in a TCP proxy in front of Traccar and do not expose the unencrypted port. TLS protects the data in transit; it does not prove which device is sending. Do not promise customers that positions are tamper-proof.
- Never log coordinates, tokens or raw payloads.

## 8.2 Privacy

Vehicle positions are personal data whenever the driver can be identified, which is usual in a small fleet. Excluding people from the MVP reduces the risk but does not remove these duties.

- The customer decides why vehicles are tracked and is normally the controller; UTP is the processor. Sign a processing agreement with each customer.
- Customers must inform drivers. Provide a notice template in Portuguese.
- Complete an impact assessment before the first production customer.
- No covert tracking, and no feature that hides tracking from the driver.
- Off-duty tracking schedules are planned for Release 2. Until then, warn customers whose vehicles have private use.

## 8.3 Regulatory checklist for Mozambique

This is an engineering reading of public sources, not legal advice. **A Mozambican lawyer must confirm each line before launch.**

| Topic | What the sources report | Action |
|---|---|---|
| **Platform licensing** | Decrees 59/2023 and 44/2025 require INTIC registration and licensing for digital platforms and intermediary services offered to recipients in Mozambique, wherever the provider is based. INTIC's list of categories does not mention vehicle tracking. | Ask INTIC in writing whether UTP is covered |
| **Annual fee** | 1% of gross operating revenue, with an exemption for startups up to 50,000 MT share capital and 2,500,000 MT annual revenue. Foreign providers need a local legal representative. | Include in pricing; confirm the base when revenue is split between two companies |
| **Cybersecurity** | Laws 13/2026 and 14/2026, in force since 29 September 2026, cover digital service providers: registration, security requirements, incident notification, fines. Regulations are pending. | Confirm applicability |
| **Data protection** | Approved in detail by parliament on 18 December 2026; publication pending; in force 180 days after publication. Reported duties: data protection officer, 72-hour breach notice, impact assessment, limits on transfers. | Review the published text |
| **GDPR** | Applies to the Portuguese company, including its processing of Mozambican customers' data. | Processing agreements in §8.4 |

## 8.4 Two operating companies

Proposed split, to be confirmed by a lawyer and a tax adviser in each country:

| | Mozambican company | Portuguese company |
|---|---|---|
| Role | Sells and supports UTP | Develops and hosts UTP |
| Holds | Customer contracts, INTIC registration, SIM cards, trackers | Source code, AWS account, Keycloak, Traccar |
| Data protection | Processor for its customers | Sub-processor |

**Why:** customers contract locally, licensing and SIM registration need a local entity, and infrastructure stays in one place.

**Consequences**
- A written agreement between the companies covers sub-processing, licensing of the software and payment. Payments between related companies have tax effects in both countries.
- Customer contracts name the Portuguese company and AWS as sub-processors.
- Staff in Mozambique reading data hosted in the EU may count as an international transfer under GDPR. Counsel must define the mechanism.
- If the Portuguese company also sells to customers, `organization` needs a contracting-company field. Not needed until then.

---

# 9. INFRASTRUCTURE AND OPERATIONS

- **Environments:** local (Docker Compose), staging, production. No production data outside production.
- **Production:** one VM, RDS PostgreSQL single-AZ with point-in-time recovery and 14-day backups, S3 for tiles and exports. All created by Terraform.
- **Exports:** private bucket, links valid for 15 minutes, files deleted after 24 hours.
- **Deployment:** immutable images from CI; backward-compatible migrations; rollback by redeploying the previous image.
- **Restore test:** monthly, into a separate instance, timed against the 4-hour target. A backup that was never restored does not count.
- **Traccar forwarding:** retries are off by default. Enable them and raise the queue limit above the default of 100. A reconciliation job reads the last hours from Traccar's API every 10 minutes and submits them through normal ingestion; duplicates are ignored. After an outage it extends back to the last successful run.
- **Trackers:** see ADR-019. Keep one configuration template under version control and at least one spare per ten installed.

**Alarms**

| Condition | Why |
|---|---|
| No positions from any source for 15 minutes during the day | Ingestion or Traccar is down |
| Reconciliation finds more than 1% missing | Forwarding is failing |
| Quarantine above 1% of positions | Mapping or clock problem |
| Incomplete Modulith events older than 10 minutes | Alerts are not being sent |
| External health check fails | The VM is down, so the check must run elsewhere |
| Backup or restore test fails | Recovery is not guaranteed |

Logs are structured JSON in CloudWatch, with metrics through Micrometer. Prometheus and Grafana on the same VM would fail together with it, so they are not used in the MVP.

---

# 10. TESTING

| Level | Must prove |
|---|---|
| Unit | Geofence state machine, trip detection, unit conversion, permission matrix |
| Integration (Testcontainers, same PostgreSQL major version as production) | FR-003 cases; assignment by time; every isolation rule |
| Isolation | Using the application role with **no** application filter: no tenant returns no rows; another tenant's rows are invisible and cannot be written; context does not survive the transaction |
| Contract | A captured, anonymized Traccar payload maps correctly |
| Module | Spring Modulith verification passes |
| Resilience | Stop UTP for 1 hour under load; all positions are recovered |
| Load | 100 entities at 10-second intervals for 1 hour |
| End to end | Login, live map, history, geofence alert, export |

---

# 11. BACKLOG

Task numbers from 1.1.0 are kept. New tasks start at TASK-068.

## Release 0

**EPIC-001 Foundation**
- TASK-068 Dependency compatibility spike. **First.**
- TASK-001 to TASK-010 as in 1.1.0, on the baseline in §2.
- TASK-086 Terraform for staging.

**EPIC-002 Identity and multi-tenancy**
- TASK-011 to TASK-017 as in 1.1.0.
- TASK-069 Row-level security, database roles and the CI coverage test.
- TASK-070 Entity-scoped access.
- TASK-071 Platform administrator role.

**In parallel, not dependent on code**
- TASK-075 Pilot: 4 trackers in 2 vehicles on Traccar's own interface, as in ADR-019.
- TASK-087 Agreements between the two companies.
- TASK-084 Impact assessment and processing agreement.
- TASK-085 Legal confirmation of §8.3.

## Release 1

**EPIC-003 Tracking core**
- TASK-018 to TASK-025. TASK-025 (batch) serves Traccar and reconciliation only.
- TASK-072 Source directory and assignments.
- TASK-073 Quarantine.

**EPIC-006 Vehicles and Traccar**
- TASK-042 Vehicle management.
- TASK-044 Traccar adapter.
- TASK-046 GPS source management.
- TASK-047 Telemetry mapping against real payloads.
- TASK-074 Reconciliation job.

**EPIC-004 Web**
- TASK-026 to TASK-032.
- TASK-076 Live updates by polling. Replaces TASK-033.
- TASK-077 PMTiles extract of Mozambique.

**EPIC-007 Geofencing and alerts**
- TASK-048 to TASK-053.
- TASK-078 Transition confirmation and late-position rules.
- TASK-079 Offline detection.

**EPIC-010 Privacy and audit (new)**
- TASK-080 Access audit.
- TASK-081 Retention job.
- TASK-082 Export of an entity's data.
- TASK-083 Erasure, including Traccar.

**EPIC-008 Reporting**
- TASK-055 Historical routes.
- TASK-056 Trips.
- TASK-057 Distance.
- TASK-059 CSV export.

**EPIC-009 Operations**
- TASK-060 Production images.
- TASK-061 Backups.
- TASK-062 Restore procedure and test.
- TASK-065 Monitoring and alarms.

## Later

- **Release 2:** EPIC-005 (TASK-034 to TASK-041), TASK-043 drivers, off-duty schedules, PDF export. Start with a background-location spike on real Android and iOS devices.
- **Release 3:** TASK-045 MQTT, TASK-063 on-premises installer, TASK-064 hybrid sync (one-way only), TASK-066 upgrades, TASK-067 disaster recovery.
- **Dropped:** TASK-033; TASK-054 and TASK-058, covered by the map and the alert list.

---

# 12. REPOSITORY

```text
unified-tracking-platform/
├── apps/
│   ├── backend/          # Maven project, com.utp.*
│   └── web/
├── contracts/openapi/
├── infrastructure/
│   ├── docker/
│   └── terraform/
├── docs/
│   ├── specification.md  # this document
│   ├── adr/
│   ├── privacy/
│   └── runbooks/
├── .github/workflows/
├── docker-compose.yml
├── CLAUDE.md
└── README.md
```

`apps/mobile` is added in Release 2. `apps/gps-gateway` is removed.

---

# 13. ENGINEERING RULES FOR CLAUDE CODE

1. Versions come from §2 only. Never downgrade silently.
2. Use `./mvnw`. Run `./mvnw clean verify` before declaring a task complete, and report real results.
3. One EPIC at a time, in backlog order.
4. Write the acceptance test from §5 before the implementation.
5. Every tenant table has `organization_id`, forced row-level security and composite foreign keys.
6. Never take the tenant or the entity from a client or device without checking it.
7. Traccar types stay inside `integrations`.
8. Never log coordinates or credentials.
9. Do not publish an event per position.
10. Do not add Redis, a message broker, WebSocket, CQRS, event sourcing or a new service without an ADR.
11. Schema changes only through new Flyway migrations. Never edit one already applied.
12. No covert tracking.
13. If the specification is ambiguous or wrong, stop and ask.

---

# 14. INITIALIZATION PROMPT

```text
Read docs/specification.md completely. Work on EPIC-001 only.

Start with TASK-068: build a minimal application on the baseline in section 2
with one Flyway migration that creates PostGIS and one spatial table, one JPA
entity with a geography column, one MapStruct mapper, one Modulith verification
test and one Testcontainers test. Run ./mvnw clean verify.

Report the exact versions resolved, anything incompatible, and whether to stay
on Spring Boot 4.2 or fall back to 4.1. Stop and wait for my approval.

After approval, complete EPIC-001 following section 13. Do not start EPIC-002.
```

---

# 15. OPEN POINTS

| # | Decision | Needed before | Default in this document |
|---|---|---|---|
| 1 | Role of each company | First customer contract | Split in §8.4 |
| 2 | Is UTP covered by INTIC licensing? | Charging the first customer | Assume yes |
| 3 | Hosting region | Production data | eu-west-1 |
| 4 | Final SIM operator | Fleet rollout | Vodacom, unless the pilot shows otherwise |
| 5 | SMS or WhatsApp alerts | EPIC-007 | Email only |

---

# 16. REFERENCES

**Platform**
- Spring Boot support dates: https://endoflife.date/spring-boot
- Spring Boot 4.2: https://docs.spring.io/spring-boot/4.2/system-requirements.html
- Spring Modulith: https://docs.spring.io/spring-modulith/reference/
- Keycloak 26.8.4: https://www.keycloak.org/2026/12/keycloak-2684-released
- Traccar forwarding: https://www.traccar.org/forward/
- PostGIS on RDS: https://docs.aws.amazon.com/AmazonRDS/latest/PostgreSQLReleaseNotes/postgresql-extensions.html
- Protomaps downloads: https://docs.protomaps.com/basemaps/downloads

**Tracker and networks**
- FMC130 specification: https://wiki.teltonika-gps.com/view/FMC130_General_description
- FMC130 TLS settings: https://wiki.teltonika-gps.com/view/FMC130_GPRS_settings
- FMC130 datasheet: https://ico.de/img-61/pdf/ntgps03/DS-FMC130.pdf
- FMC130 on Traccar: https://traccar.org/forums/topic/teltonika-fmu130-3g-and-fmc130-4g
- Mobile bands in Mozambique (third party): https://www.kimovil.com/en/frequency-checker/MZ
- Network quality study: https://techafricanews.com/2025/09/08/mozambique-exposes-service-quality-failures-among-mobile-operators/
- Type approval (third party): https://ib-lenhardt.com/type-approval/mozambique

**Mozambique**
- INTIC licensing regime: https://intic.gov.mz/registo-e-licenciamento/
- INTIC questions and answers: https://intic.gov.mz/wp-content/uploads/2026/03/Questoes-sobre-Regulamento-de-Registo-e-Licenciamento-de-Provedores-e-Operadores_Janeiro_2026.pdf
- Licences and foreign providers (AIM): https://aimnews.org/2026/06/08/operadores-digitais-vao-pagar-1-das-receitas-ao-estado-a-partir-de-2027/
- Cybersecurity laws (PLMJ summary): https://www.plmj.com/xms/files/07_Guias_e_Manuais/2026/Regime_Juridico_da_Seguranca_Cibernetica.pdf
- Data protection bill: https://ppc.land/mozambique-bill-treats-everyone-under-18-as-a-child-for-data-consent/
