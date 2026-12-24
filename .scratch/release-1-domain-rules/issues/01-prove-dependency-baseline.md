# 01: Prove the dependency baseline (TASK-068)

**What to build:** The compatibility spike runs completely on the version baseline of specification 1.2.0 §2, and its result is presented to the user, who decides whether to stay on Spring Boot 4.2 or fall back to 4.1. Needs Docker running.

**Blocked by:** None (can start immediately)

**Status:** done

**Spec:** `../PRD.md`

- [x] The full build passes, including the Testcontainers tests against PostgreSQL 18 and PostGIS 3.6, or each incompatibility is reported
- [x] The report lists the exact versions resolved and recommends 4.2 or 4.1
- [x] The user has approved the result. An agent must stop here and wait

## Comments

2026-12-24: `verify.sh` passed, 4 of 4 tests. Resolved: Java 25.0.4.1, Maven 3.9.16, Spring Boot 4.2.1, Spring Framework 7.1.1, Spring Modulith 2.2.0, Hibernate 7.4.18.Final, Flyway 12.11.0, PostgreSQL driver 42.7.15, MapStruct 1.6.3, Testcontainers 2.0.5, JUnit 6.1.3, PostgreSQL 18.6, PostGIS 3.6.4. No incompatibilities. The user approved staying on Spring Boot 4.2. Not covered: Keycloak and Modulith's event publication registry.
