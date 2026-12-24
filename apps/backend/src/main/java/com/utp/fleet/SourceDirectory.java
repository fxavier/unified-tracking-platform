package com.utp.fleet;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Answers which organization a source belongs to, and which tracked entity it was reporting for at a given moment. */
@Component
@Transactional(readOnly = true)
public class SourceDirectory {

    /** How far ahead of the real time a tracker's clock may be for what it recorded to be accepted. */
    public static final Duration CLOCK_TOLERANCE = Duration.ofMinutes(5);

    /**
     * @param revokedAt null while in use
     * @param availableFrom from when it is this organization's: when it registered it, but not before the clock tolerance
     *                      has passed since the previous one revoked it. Null when no other had it before
     */
    public record Source(UUID organizationId, UUID sourceId, Instant revokedAt, Instant availableFrom) {

        /** What it recorded before belongs to another organization or to nobody, as does what it records after being revoked. */
        public boolean owns(Instant recordedAt) {
            return (availableFrom == null || !recordedAt.isBefore(availableFrom)) && (revokedAt == null || recordedAt.isBefore(revokedAt));
        }
    }

    private final JdbcClient jdbc;

    SourceDirectory(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** The only lookup that works before the organization is known. */
    public Optional<Source> find(String provider, String externalId) {
        return jdbc.sql("SELECT organization_id, source_id, revoked_at, available_from FROM source_directory WHERE provider = ? AND external_id = ?")
                .params(provider, externalId).query(Source.class).optional();
    }

    /** Every identifier of a provider that is in use, whichever organization it belongs to. */
    public List<String> externalIds(String provider) {
        return jdbc.sql("SELECT external_id FROM source_directory WHERE provider = ? AND revoked_at IS NULL").param(provider).query(String.class).list();
    }

    /** @param lastReportedAt null when it has never reported */
    public record LastReport(String externalId, Instant lastReportedAt) {
    }

    public List<LastReport> lastReports() {
        return jdbc.sql("""
                        SELECT external_id, last_received_at AS last_reported_at FROM tracking_source
                        WHERE status = 'ACTIVE' ORDER BY external_id
                        """)
                .query(LastReport.class).list();
    }

    /** Whether or not what it sent could be used. */
    @Transactional
    public void reported(UUID sourceId, Instant at) {
        jdbc.sql("UPDATE tracking_source SET last_received_at = :at WHERE id = :id AND (last_received_at IS NULL OR last_received_at < :at)")
                .param("at", Timestamp.from(at)).param("id", sourceId).update();
    }

    public Instant registeredAt(UUID sourceId) {
        return jdbc.sql("SELECT created_at FROM tracking_source WHERE id = ?").param(sourceId).query(Timestamp.class).single().toInstant();
    }

    public Optional<UUID> entityAt(UUID sourceId, Instant moment) {
        return jdbc.sql("SELECT entity_id FROM source_assignment WHERE source_id = ? AND valid_during @> CAST(? AS timestamptz)")
                .params(sourceId, Timestamp.from(moment)).query(UUID.class).optional();
    }
}
