package com.utp.audit;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Records who did what. Never pass coordinates or free text. */
@Component
public class Audit {

    private final JdbcClient jdbc;
    private final Clock clock;

    Audit(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional
    public void record(UUID organizationId, UUID actorId, String action) {
        record(organizationId, actorId, action, null);
    }

    @Transactional
    public void record(UUID organizationId, UUID actorId, String action, UUID entityId) {
        insert(organizationId, actorId, action, entityId, null, null, null);
    }

    /** Someone looked at, exported or erased where an entity was during a period. */
    @Transactional
    public void recordView(UUID organizationId, UUID actorId, String action, UUID entityId, Instant from, Instant to,
            Purpose purpose) {
        insert(organizationId, actorId, action, entityId, from, to, purpose);
    }

    private void insert(UUID organizationId, UUID actorId, String action, UUID entityId, Instant from, Instant to,
            Purpose purpose) {
        jdbc.sql("""
                        INSERT INTO audit_event (id, organization_id, actor_id, action, entity_id, period, purpose, occurred_at)
                        VALUES (:id, :organization, :actor, :action, :entity,
                            CASE WHEN CAST(:to AS timestamptz) IS NOT NULL THEN tstzrange(:from, :to) END, :purpose, :now)
                        """)
                .param("id", UUID.randomUUID()).param("organization", organizationId).param("actor", actorId)
                .param("action", action).param("entity", entityId)
                .param("from", from == null ? null : from.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("to", to == null ? null : to.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("purpose", purpose == null ? null : purpose.name()).param("now", Timestamp.from(clock.instant()))
                .update();
    }
}
