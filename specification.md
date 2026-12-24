# UNIFIED TRACKING PLATFORM (UTP)
## Engineering Specification Package

**Version:** 1.1.0  
**Status:** Proposed — Engineering Baseline  
**Product:** Enterprise Tracking Platform  
**Java:** 25 LTS  
**Backend:** Spring Boot 3.5.x  
**Architecture:** Modular Monolith  
**Deployment:** Cloud / On-premises / Hybrid

---

# 1. TECHNOLOGY BASELINE

## 1.1 Backend

| Component | Technology | Version policy |
|---|---|---|
| JDK | Eclipse Temurin / OpenJDK | 25 LTS |
| Language | Java | 25 |
| Framework | Spring Boot | 3.5.x |
| Framework architecture | Spring Modulith | 1.4.x |
| Build | Apache Maven | 3.9.x |
| Persistence | Spring Data JPA | Boot-managed |
| ORM | Hibernate ORM | Boot-managed |
| Spatial persistence | Hibernate Spatial | Compatible Boot-managed version |
| Database | PostgreSQL | Supported stable release |
| Geospatial | PostGIS | Compatible stable release |
| Migrations | Flyway | Boot-compatible release |
| Security | Spring Security | Boot-managed |
| Identity | Keycloak | Supported stable release |
| Mapping | MapStruct | Java 25 compatibility verified |
| Boilerplate | Lombok | Java 25 compatibility verified |
| Validation | Jakarta Bean Validation | Boot-managed |
| API | Spring Web MVC | Boot-managed |
| Real-time | Spring WebSocket | Boot-managed |
| Messaging | MQTT | Eclipse Paho or compatible client |
| Cache | Redis | Spring Data Redis |
| Testing | JUnit 5 | Boot-managed |
| Integration testing | Testcontainers | Compatible stable release |
| Architecture testing | Spring Modulith | 1.4.x |
| Observability | Micrometer + OpenTelemetry | Compatible stable releases |

**Version management rules:**

1. Use Spring Boot dependency management.
2. Do not manually override Spring Framework or Hibernate versions without an ADR.
3. Pin all external dependency versions.
4. Use Maven Wrapper.
5. Verify Java 25 compatibility for annotation processors.
6. Do not use SNAPSHOT dependencies in production.

## 1.2 Frontend

| Component | Technology |
|---|---|
| Framework | React |
| Language | TypeScript |
| Build | Vite |
| UI | Tailwind CSS + shadcn/ui |
| State | Redux Toolkit, where necessary |
| Server state | TanStack Query |
| Forms | React Hook Form |
| Validation | Zod |
| Maps | MapLibre GL |
| Real-time | WebSocket |

## 1.3 Mobile

| Component | Technology |
|---|---|
| Framework | Flutter |
| Language | Dart |
| State | Bloc/Cubit |
| Dependency injection | get_it |
| Local persistence | SQLite |
| Secure storage | Platform secure storage |
| Location | Geolocator |
| Networking | Dio |

## 1.4 Infrastructure

- Docker.
- Docker Compose.
- Kubernetes, optionally.
- Terraform.
- PostgreSQL + PostGIS.
- Redis.
- Eclipse Mosquitto or EMQX.
- Keycloak.
- Prometheus.
- Grafana.
- OpenTelemetry Collector.
- S3-compatible object storage.

---

# 2. JAVA 25 ENGINEERING STANDARDS

## 2.1 Compilation

All backend modules must compile against Java 25.

Maven configuration:

```xml
<properties>
    <java.version>25</java.version>
    <maven.compiler.release>25</maven.compiler.release>

    <project.build.sourceEncoding>
        UTF-8
    </project.build.sourceEncoding>

    <spring-boot.version>3.5.16</spring-boot.version>
    <spring-modulith.version>1.4.0</spring-modulith.version>
</properties>
```

Use the latest compatible patch release within the approved baseline and manage Spring Modulith through its BOM.

Example compiler configuration:

```xml
<plugin>
    <groupId>org.apache.maven.plugins</groupId>
    <artifactId>maven-compiler-plugin</artifactId>
    <configuration>
        <release>25</release>
        <parameters>true</parameters>
    </configuration>
</plugin>
```

## 2.2 Java 25 Features and Practices

Use Java 25 features when they improve readability, safety or performance.

Recommended:

- Records for immutable DTOs and API responses.
- Sealed interfaces for controlled domain hierarchies.
- Pattern matching for `instanceof`.
- Switch expressions.
- Text blocks for SQL and structured text.
- Modern collection APIs.
- Virtual threads for suitable blocking workloads.
- Structured concurrency only when its API maturity and compatibility are explicitly verified.
- Primitive types and collections where appropriate for high-volume processing.

Do not adopt language features simply because they are new.

## 2.3 Virtual Threads

Virtual threads may be evaluated for blocking I/O operations.

Configuration:

```yaml
spring:
  threads:
    virtual:
      enabled: true
```

Before enabling globally, benchmark:

- Position ingestion.
- JDBC operations.
- MQTT processing.
- WebSocket connections.
- External API calls.

Virtual threads do not replace database connection pooling or backpressure.

## 2.4 Java 25 Compatibility Verification

CI must verify:

```bash
java -version
./mvnw -version
./mvnw clean verify
```

The build environment, Maven compiler and runtime containers must all use Java 25.

Pay particular attention to:

- Lombok annotation processing.
- MapStruct annotation processing.
- Bytecode instrumentation.
- Test coverage agents.
- Native libraries.
- Third-party GPS protocol libraries.

---

# 3. PRODUCT REQUIREMENTS DOCUMENT

## 3.1 Product Vision

UTP is a multi-tenant enterprise platform for monitoring authorized people, devices and vehicles.

The platform provides a common tracking infrastructure independent of GPS hardware manufacturers and deployment environments.

## 3.2 Business Objectives

1. Unified tracking.
2. Real-time location visibility.
3. Historical movement analysis.
4. Device and fleet management.
5. Geofencing and alerts.
6. Third-party GPS integration.
7. Customer data ownership.
8. Cloud and local deployment.

## 3.3 Functional Modules

| Module | Responsibility |
|---|---|
| Identity | Authentication and authorization |
| Organization | Multi-tenant management |
| People | Authorized people tracking |
| Devices | Device registration and monitoring |
| Vehicles | Vehicle and fleet management |
| Tracking | Position ingestion and history |
| Geofencing | Geographic zones and events |
| Alerts | Notifications and alert lifecycle |
| Integrations | GPS, MQTT and external APIs |
| Reporting | Historical and operational reporting |
| Audit | Access and change history |
| Deployment | Cloud and customer environments |

## 3.4 Functional Requirements

**FR-001 Organization Management**
- Create and manage organizations.
- Manage users and permissions.
- Configure retention policies.
- Isolate tenant data.

**FR-002 People Tracking**
- Register people.
- Associate mobile devices.
- Manage tracking permissions and sessions.
- Collect authorized GPS positions.
- Display current and historical locations.
- Support temporary sharing.
- Support SOS.

**FR-003 Device Tracking**
- Register devices.
- Manage device identities.
- Monitor connectivity.
- Monitor battery when supported.
- Display last position.
- Revoke device access.

**FR-004 Vehicle Tracking**
- Register vehicles.
- Associate drivers and GPS devices.
- Monitor speed and direction.
- Record trips.
- Monitor ignition and mileage when supported.
- Generate operational alerts.

**FR-005 Position Management**
- Ingest GPS events.
- Validate source identity.
- Validate coordinates.
- Detect duplicates.
- Handle delayed events.
- Store historical positions.
- Maintain latest positions.

**FR-006 Geofencing**
- Circular and polygon zones.
- Entry and exit events.
- Entity-specific rules.
- Event history.

**FR-007 Alerts**
- Geofence events.
- Device offline.
- Low battery.
- Overspeed.
- SOS.
- Unauthorized device.
- GPS signal loss.

**FR-008 Reporting**
- Current locations.
- Historical movements.
- Vehicle trips.
- Distance travelled.
- Geofence history.
- Device availability.
- Alert history.

**FR-009 Integrations**
- REST.
- MQTT.
- GPS protocol adapters.
- Traccar.
- External webhooks.

**FR-010 Compliance**
- Audit access.
- Data retention.
- Export.
- Deletion workflows.
- Privacy controls.

---

# 4. ARCHITECTURE — C4 MODEL

## C1 — System Context

```mermaid
flowchart TB
    ADMIN[Organization Admin]
    OP[Tracking Operator]
    PERSON[Tracked Person]
    FLEET[Fleet Manager]

    UTP[Unified Tracking Platform]

    MOBILE[Mobile App]
    GPS[GPS Trackers]
    IOT[IoT Devices]
    EXTERNAL[External Systems]
    MAP[Map Provider]

    ADMIN --> UTP
    OP --> UTP
    FLEET --> UTP
    PERSON --> MOBILE
    MOBILE --> UTP
    GPS --> UTP
    IOT --> UTP
    EXTERNAL --> UTP
    UTP --> MAP
```

## C2 — Containers

```mermaid
flowchart TB
    WEB[React + TypeScript]
    MOBILE[Flutter]
    IAM[Keycloak]
    API[Java 25 Spring Boot]
    MQTT[MQTT Broker]
    GPS[Traccar Adapter]
    DB[(PostgreSQL + PostGIS)]
    REDIS[(Redis)]
    STORAGE[(Object Storage)]

    WEB --> IAM
    MOBILE --> IAM
    WEB --> API
    MOBILE --> API
    MQTT --> API
    GPS --> API
    API --> DB
    API --> REDIS
    API --> STORAGE
```

## C3 — Backend Modules

```mermaid
flowchart TB
    API[REST API / WebSocket]

    subgraph UTP["Java 25 Spring Boot Modular Monolith"]
        ID[Identity]
        ORG[Organization]
        PEOPLE[People]
        DEVICES[Devices]
        VEHICLES[Vehicles]
        TRACKING[Tracking]
        GEO[Geofencing]
        ALERTS[Alerts]
        INTEGRATION[Integrations]
        REPORTS[Reporting]
        AUDIT[Audit]
    end

    API --> ID
    API --> ORG
    API --> PEOPLE
    API --> DEVICES
    API --> VEHICLES
    API --> TRACKING
    API --> GEO
    API --> ALERTS
    API --> REPORTS
    INTEGRATION --> TRACKING
    TRACKING --> GEO
    GEO --> ALERTS
    AUDIT --> TRACKING
```

---

# 5. ARCHITECTURAL DECISIONS (ADR)

| ADR | Decision |
|---|---|
| ADR-001 | Modular Monolith |
| ADR-002 | Java 25 LTS |
| ADR-003 | Spring Boot 3.5.x |
| ADR-004 | Spring Modulith 1.4.x |
| ADR-005 | PostgreSQL + PostGIS |
| ADR-006 | Keycloak |
| ADR-007 | React + TypeScript |
| ADR-008 | Flutter |
| ADR-009 | MQTT |
| ADR-010 | Traccar adapter |
| ADR-011 | Cloud + On-premises + Hybrid |
| ADR-012 | Multi-tenancy |
| ADR-013 | Position retention |
| ADR-014 | Transactional event processing |
| ADR-015 | Privacy and security by design |

## ADR-002: Java 25

**Decision:** Java 25 LTS.

Reasons:
- Long-term support release.
- Modern language features.
- Virtual thread support.
- Performance improvements.
- Modern JVM capabilities.

## ADR-003: Spring Boot 3.5

**Decision:** Spring Boot 3.5.x.

Reasons:
- Official Java 25 compatibility.
- Mature Spring ecosystem.
- Compatibility with Spring Modulith 1.4.
- Lower migration risk than immediately adopting a new Spring Boot major version.

Spring Boot 4 can be evaluated through a future ADR after validating the full dependency ecosystem.

## ADR-004: Spring Modulith

**Decision:** Spring Modulith 1.4.x.

Enforce:
- Explicit module ownership.
- Controlled dependencies.
- Module-level integration tests.
- Architecture verification.

Do not introduce DDD, CQRS or event sourcing as architectural requirements.

---

# 6. DATABASE AND ERD

## Core Entities

- Organization.
- AppUser.
- TrackedEntity.
- PersonDetails.
- VehicleDetails.
- DeviceDetails.
- TrackingSource.
- Position.
- TrackingSession.
- TrackingPermission.
- Geofence.
- GeofenceEvent.
- Alert.

## Domain Relationships

```mermaid
erDiagram
    ORGANIZATION ||--o{ TRACKED_ENTITY : owns
    ORGANIZATION ||--o{ APP_USER : contains
    TRACKED_ENTITY ||--o{ TRACKING_SOURCE : uses
    TRACKED_ENTITY ||--o{ POSITION : produces
    TRACKED_ENTITY ||--o{ TRACKING_SESSION : has
    TRACKED_ENTITY ||--o| PERSON_DETAILS : person
    TRACKED_ENTITY ||--o| VEHICLE_DETAILS : vehicle
    TRACKED_ENTITY ||--o| DEVICE_DETAILS : device
    ORGANIZATION ||--o{ GEOFENCE : defines
    GEOFENCE ||--o{ GEOFENCE_EVENT : generates
    APP_USER ||--o{ TRACKING_PERMISSION : receives
```

## Position Schema

```sql
CREATE TABLE position (
    id UUID PRIMARY KEY,
    organization_id UUID NOT NULL,
    entity_id UUID NOT NULL,
    source_id UUID NOT NULL,
    event_id VARCHAR(128) NOT NULL,
    location GEOGRAPHY(Point, 4326) NOT NULL,
    recorded_at TIMESTAMPTZ NOT NULL,
    received_at TIMESTAMPTZ NOT NULL,
    accuracy_meters DOUBLE PRECISION,
    speed_kmh DOUBLE PRECISION,
    heading DOUBLE PRECISION
);
```

Indexes:

```sql
CREATE INDEX idx_position_entity_time
ON position (entity_id, recorded_at DESC);

CREATE INDEX idx_position_location
ON position USING GIST (location);

CREATE UNIQUE INDEX uq_position_source_event
ON position (source_id, event_id);
```

All schema changes must use Flyway.

Position storage must support time partitioning when justified by volume. Partitioning strategy must be tested before production.

---

# 7. API CONTRACTS

Base URL:

`/api/v1`

| Method | Endpoint | Purpose |
|---|---|---|
| POST | /organizations | Create organization |
| GET | /organizations | List organizations |
| POST | /entities | Register entity |
| GET | /entities | List entities |
| POST | /tracking/positions | Submit position |
| POST | /tracking/positions/batch | Batch ingestion |
| GET | /tracking/entities/{id}/latest | Latest position |
| GET | /tracking/entities/{id}/history | History |
| POST | /tracking/sessions | Start session |
| POST | /tracking/sessions/{id}/stop | Stop session |
| POST | /geofences | Create geofence |
| GET | /alerts | List alerts |

## Position Request

```json
{
  "eventId": "evt-001",
  "entityId": "uuid",
  "sourceId": "uuid",
  "recordedAt": "2026-12-23T17:30:00Z",
  "location": {
    "latitude": 41.1496,
    "longitude": -8.6109,
    "accuracyMeters": 8.5
  },
  "telemetry": {
    "speedKmh": 45,
    "batteryPercentage": 78
  }
}
```

## API Standards

- OpenAPI 3.1.
- RFC 9457 error responses.
- UUID identifiers.
- UTC timestamps.
- Cursor pagination for large histories.
- Idempotency.
- Rate limiting.
- Tenant authorization.
- Versioned contracts.

---

# 8. MQTT AND GPS INTEGRATION

Topic:

`tracking/v1/{tenantId}/{sourceId}/position`

Requirements:
- TLS.
- Individual device authentication.
- Topic ACL.
- Tenant derived from authenticated credentials.
- Schema validation.
- Idempotency.
- QoS configuration.
- Reconnection support.

Traccar must remain an external integration adapter.

The core tracking domain must not depend on Traccar-specific identifiers or internal data structures.

---

# 9. SECURITY AND PRIVACY

## Authentication

- Keycloak.
- OIDC.
- Authorization Code + PKCE.
- MFA for privileged accounts.
- Short-lived access tokens.
- Secure service identities.

## Authorization

RBAC permissions:

```text
organization:read
organization:update
tracking:read
tracking:read_history
tracking:start
tracking:stop
people:read
people:update
devices:read
devices:manage
vehicles:read
vehicles:manage
geofence:create
geofence:update
alerts:read
audit:read
```

## Privacy

- Transparent tracking.
- Appropriate legal basis.
- Consent when applicable.
- Revocable permissions.
- Purpose limitation.
- Retention policies.
- Restricted history access.
- Audit trails.
- GDPR compliance.

Never implement covert tracking or unauthorized background location collection.

---

# 10. OBSERVABILITY

Use:
- Micrometer.
- OpenTelemetry.
- Prometheus.
- Grafana.

Monitor:
- Position ingestion throughput.
- Processing latency.
- GPS source availability.
- MQTT connections.
- Database latency.
- WebSocket connections.
- Rejected events.
- Geofence processing.
- API error rate.

Logs must be structured JSON.

Do not expose raw location histories or credentials in logs.

---

# 11. TESTING STRATEGY

## Unit Tests

- Position validation.
- Geofence calculations.
- Tracking sessions.
- Tenant isolation logic.
- Idempotency.
- Authorization.

## Integration Tests

Testcontainers:
- PostgreSQL + PostGIS.
- Redis.
- MQTT.
- Keycloak.

## Architecture Tests

Use Spring Modulith:

- Verify module boundaries.
- Detect forbidden dependencies.
- Validate module structure.
- Test module integration.

## Java 25 Tests

CI must run on JDK 25.

Verify:
- Compilation.
- Annotation processing.
- Test execution.
- Bytecode instrumentation.
- Runtime behavior.
- Docker image execution.

## Performance Tests

Initial targets:

| Metric | Target |
|---|---:|
| Position ingestion | 1,000 events/sec |
| Dashboard concurrent users | 500 |
| WebSocket connections | 1,000 |
| API availability | 99.9% |

These targets require reproducible benchmarks.

---

# 12. MONOREPO STRUCTURE

```text
unified-tracking-platform/
│
├── apps/
│   ├── backend/
│   ├── web/
│   ├── mobile/
│   └── gps-gateway/
│
├── infrastructure/
│   ├── docker/
│   ├── kubernetes/
│   ├── terraform/
│   └── monitoring/
│
├── contracts/
│   ├── openapi/
│   ├── asyncapi/
│   └── schemas/
│
├── docs/
│   ├── prd/
│   ├── architecture/
│   ├── adr/
│   ├── database/
│   ├── integrations/
│   ├── security/
│   ├── testing/
│   ├── deployment/
│   └── backlog/
│
├── scripts/
├── .github/workflows/
├── docker-compose.yml
├── pom.xml
├── mvnw
├── CLAUDE.md
└── README.md
```

## Backend Package Structure

```text
com.utp/
├── identity/
├── organization/
├── people/
├── devices/
├── vehicles/
├── tracking/
├── geofencing/
├── alerts/
├── integrations/
├── reporting/
├── audit/
└── shared/
```

Each module owns its application logic and persistence access.

Use Spring Modulith to verify boundaries.

---

# 13. DEVELOPMENT BACKLOG

## EPIC-001: Foundation

- TASK-001 Initialize monorepo.
- TASK-002 Configure JDK 25.
- TASK-003 Configure Maven Wrapper.
- TASK-004 Initialize Spring Boot.
- TASK-005 Configure Spring Modulith.
- TASK-006 Configure PostgreSQL + PostGIS.
- TASK-007 Configure Flyway.
- TASK-008 Configure Docker Compose.
- TASK-009 Configure CI.
- TASK-010 Configure automated testing.

## EPIC-002: Identity and Multi-tenancy

- TASK-011 Deploy Keycloak.
- TASK-012 Configure OIDC.
- TASK-013 Organization management.
- TASK-014 User management.
- TASK-015 Tenant context.
- TASK-016 RBAC.
- TASK-017 Tenant isolation tests.

## EPIC-003: Tracking Core

- TASK-018 Tracked entity.
- TASK-019 Tracking source.
- TASK-020 Position ingestion.
- TASK-021 Position validation.
- TASK-022 Idempotency.
- TASK-023 Latest position.
- TASK-024 Historical positions.
- TASK-025 Batch ingestion.

## EPIC-004: Web

- TASK-026 React initialization.
- TASK-027 Authentication.
- TASK-028 Dashboard layout.
- TASK-029 Entity registry.
- TASK-030 Live map.
- TASK-031 Entity details.
- TASK-032 History.
- TASK-033 WebSocket updates.

## EPIC-005: Mobile

- TASK-034 Flutter initialization.
- TASK-035 Authentication.
- TASK-036 Permission management.
- TASK-037 Location collection.
- TASK-038 Encrypted offline queue.
- TASK-039 Synchronization.
- TASK-040 Session management.
- TASK-041 SOS.

## EPIC-006: GPS and Vehicles

- TASK-042 Vehicle management.
- TASK-043 Driver association.
- TASK-044 Traccar integration.
- TASK-045 MQTT ingestion.
- TASK-046 GPS source management.
- TASK-047 Telemetry mapping.

## EPIC-007: Geofencing and Alerts

- TASK-048 Geofence management.
- TASK-049 Circular geofences.
- TASK-050 Polygon geofences.
- TASK-051 Entry/exit detection.
- TASK-052 Alert lifecycle.
- TASK-053 Notifications.

## EPIC-008: Reporting

- TASK-054 Current location reports.
- TASK-055 Historical routes.
- TASK-056 Vehicle trips.
- TASK-057 Distance calculation.
- TASK-058 Alert reports.
- TASK-059 CSV/PDF export.

## EPIC-009: Enterprise Deployment

- TASK-060 Production Docker images.
- TASK-061 Backup automation.
- TASK-062 Restore procedures.
- TASK-063 On-premises installer.
- TASK-064 Hybrid synchronization.
- TASK-065 Monitoring.
- TASK-066 Upgrade procedures.
- TASK-067 Disaster recovery.

---

# 14. CLAUDE CODE ENGINEERING RULES

Claude Code must:

1. Use Java 25 exclusively for backend development.
2. Use Maven Wrapper.
3. Use Spring Boot 3.5.x.
4. Use Spring Modulith 1.4.x.
5. Respect the approved dependency baseline.
6. Never silently downgrade the Java version.
7. Verify third-party Java 25 compatibility.
8. Never introduce microservices without an ADR.
9. Never introduce unnecessary DDD, CQRS or event sourcing.
10. Use Flyway for database migrations.
11. Use DTOs for external API contracts.
12. Enforce tenant ownership on every operation.
13. Never trust client-provided tenant identity.
14. Write tests for every business feature.
15. Test module boundaries.
16. Validate GPS input.
17. Prevent duplicate position events.
18. Never expose sensitive location data in logs.
19. Document architectural changes.
20. Keep all dependency versions pinned.
21. Run the full build before declaring tasks complete.
22. Do not implement covert tracking.

## Development Workflow

For every task:

1. Read the requirement.
2. Inspect the repository.
3. Identify affected modules.
4. Define acceptance criteria.
5. Write tests.
6. Implement the smallest complete solution.
7. Run tests.
8. Run static analysis.
9. Review security implications.
10. Update documentation.

Never implement multiple dependent EPICs simultaneously.

---

# 15. INITIAL RELEASE SCOPE

## MVP

Mandatory:

- Java 25 backend.
- Multi-tenant organizations.
- Keycloak authentication.
- People, devices and vehicles registry.
- GPS position ingestion.
- Position history.
- Live tracking dashboard.
- Geofencing.
- Basic alerts.
- Traccar integration.
- Docker Compose deployment.
- Audit and privacy controls.

## Release 2

- Flutter application.
- Offline synchronization.
- Advanced fleet management.
- MQTT integrations.
- Hybrid synchronization.
- Advanced reporting.

## Release 3

- Enterprise analytics.
- High availability.
- Kubernetes.
- Advanced telemetry.
- Multiple GPS providers.
- Enterprise licensing.

---

# 16. JAVA 25 ACCEPTANCE CRITERIA

The backend foundation is not complete until:

- JDK 25 is installed and verified.
- Maven Wrapper executes using JDK 25.
- Maven compiler release is 25.
- Spring Boot compiles and runs on Java 25.
- Spring Modulith module verification passes.
- Lombok and MapStruct annotation processing works.
- Testcontainers integration tests pass.
- PostgreSQL/PostGIS integration works.
- Docker runtime uses a Java 25 image.
- CI executes using JDK 25.
- No unsupported or experimental dependencies remain.
- `mvn clean verify` succeeds.

---

# 17. CLAUDE CODE — INITIALIZATION PROMPT

Read the complete specification:

`docs/architecture/ENGINEERING-SPECIFICATION.md`

Initialize the Unified Tracking Platform repository.

STRICT TECHNICAL BASELINE:

- Java 25 LTS.
- Spring Boot 3.5.x.
- Spring Modulith 1.4.x.
- Maven Wrapper.
- PostgreSQL + PostGIS.
- Flyway.
- Keycloak.
- Docker Compose.

IMPORTANT:

1. Verify the installed JDK is Java 25.
2. Verify Maven is executing with Java 25.
3. Configure Maven compilation with release 25.
4. Verify compatibility of every selected dependency.
5. Do not silently downgrade Java.
6. Do not use SNAPSHOT dependencies.
7. Use Spring Boot dependency management.
8. Do not introduce microservices.
9. Do not introduce unnecessary DDD, CQRS or event sourcing.

START WITH EPIC-001 ONLY.

Before implementation:

- Inspect the repository.
- Present the proposed directory structure.
- Present the dependency baseline.
- Identify Java 25 compatibility risks.
- Define acceptance criteria.

After approval:

- Initialize the backend.
- Configure the Maven Wrapper.
- Configure Spring Modulith.
- Configure PostgreSQL/PostGIS.
- Configure Flyway.
- Configure Docker Compose.
- Configure CI.
- Implement foundation tests.

Do not proceed to EPIC-002 until EPIC-001 is complete.

At completion, report:

- Files created and modified.
- Java version.
- Maven version.
- Spring Boot version.
- Spring Modulith version.
- Dependency compatibility findings.
- Test execution results.
- Commands to run the application.
- Remaining risks and limitations.

---

# 18. OFFICIAL TECHNICAL REFERENCES

- Java 25: https://openjdk.org/projects/jdk/25/
- Java Documentation: https://docs.oracle.com/en/java/javase/25/
- Spring Boot 3.5: https://docs.spring.io/spring-boot/3.5/reference/
- Spring Modulith: https://docs.spring.io/spring-modulith/reference/
- Maven: https://maven.apache.org/
- PostgreSQL: https://www.postgresql.org/docs/
- PostGIS: https://postgis.net/documentation/
- Keycloak: https://www.keycloak.org/documentation
- Testcontainers: https://testcontainers.com/
- Flutter: https://docs.flutter.dev/
- MapLibre: https://maplibre.org/
- Traccar: https://www.traccar.org/documentation/

---

# FINAL ENGINEERING PRINCIPLE

Build UTP as a modular, secure and scalable tracking platform using Java 25 LTS.

Keep the business domain independent of GPS manufacturers, map providers, mobile platforms and deployment infrastructure.

Prioritize correctness, data isolation, privacy, operational reliability and maintainability over architectural complexity.
