package com.utp.tracking.internal;

import com.utp.audit.ExpiringData;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;

@Configuration
class TrackingRetention {

    @Bean
    ExpiringData expiringPositions(JdbcClient jdbc) {
        // Entity by entity, because that is what the index on this large table starts with. An entity cannot be deleted
        // while it has positions.
        return ExpiringData.rows(jdbc, "position", """
                ctid = ANY (ARRAY(SELECT old.ctid FROM tracked_entity e, LATERAL (
                    SELECT p.ctid FROM position p WHERE p.entity_id = e.id AND p.recorded_at < :expired LIMIT 5000) old LIMIT 5000))
                """);
    }

    @Bean
    ExpiringData expiringLatestPositions(JdbcClient jdbc) {
        return ExpiringData.rows(jdbc, "latest_position", "recorded_at < :expired");
    }

    /** Nobody can use a quarantined position, so it goes sooner. */
    @Bean
    ExpiringData expiringQuarantine(JdbcClient jdbc) {
        return ExpiringData.rows(jdbc, "position_quarantine", "received_at < CAST(:now AS timestamptz) - interval '14 days'");
    }
}
