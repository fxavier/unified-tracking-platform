package com.utp.audit;

import java.time.Clock;
import java.time.OffsetDateTime;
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
        jdbc.sql("""
                        INSERT INTO audit_event (id, organization_id, actor_id, action, entity_id, occurred_at)
                        VALUES (?, ?, ?, ?, ?, ?)
                        """)
                .params(UUID.randomUUID(), organizationId, actorId, action, entityId,
                        OffsetDateTime.now(clock.withZone(ZoneOffset.UTC)))
                .update();
    }
}
