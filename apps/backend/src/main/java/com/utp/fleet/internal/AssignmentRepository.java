package com.utp.fleet.internal;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.utp.audit.Removal;
import com.utp.audit.Removals;
import com.utp.audit.RepeatableRemoval;
import com.utp.organization.Tenant;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/** Uses SQL directly because JPA has no mapping for time ranges. */
@Repository
class AssignmentRepository implements RepeatableRemoval {

    private static final String KIND = "ASSIGNMENT";

    record State(Instant to) {
    }

    record AssignmentView(UUID id, UUID sourceId, UUID entityId, String entityName, Instant from, Instant to) {
    }

    record SourceView(UUID id, String externalId, String model, String status, UUID assignmentId, UUID entityId,
            String entityName, Instant assignedFrom) {
    }

    private final JdbcClient jdbc;
    private final Removals removals;

    AssignmentRepository(JdbcClient jdbc, Removals removals) {
        this.removals = removals;
        this.jdbc = jdbc;
    }

    List<SourceView> sources(Instant now) {
        return jdbc.sql("""
                        SELECT s.id, s.external_id, s.model, s.status, a.id AS assignment_id, e.id AS entity_id,
                               e.name AS entity_name, lower(a.valid_during) AS assigned_from
                        FROM tracking_source s
                        LEFT JOIN source_assignment a ON a.source_id = s.id AND a.valid_during @> CAST(:now AS timestamptz)
                        LEFT JOIN tracked_entity e ON e.id = a.entity_id
                        ORDER BY s.external_id
                        """)
                .param("now", Timestamp.from(now)).query(SourceView.class).list();
    }

    List<AssignmentView> ofSource(UUID sourceId) {
        return jdbc.sql("""
                        SELECT a.id, a.source_id, a.entity_id, e.name AS entity_name,
                               lower(a.valid_during) AS "from", upper(a.valid_during) AS "to"
                        FROM source_assignment a JOIN tracked_entity e ON e.id = a.entity_id
                        WHERE a.source_id = ? ORDER BY lower(a.valid_during) DESC
                        """)
                .param(sourceId).query(AssignmentView.class).list();
    }

    void add(UUID id, UUID sourceId, UUID entityId, Instant from) {
        jdbc.sql("""
                        INSERT INTO source_assignment (id, organization_id, source_id, entity_id, valid_during)
                        VALUES (?, ?, ?, ?, tstzrange(?, NULL))
                        """)
                .params(id, Tenant.id(), sourceId, entityId, Timestamp.from(from)).update();
    }

    /** @return false when there is no such assignment that started before {@code to} and has not ended yet */
    boolean end(UUID id, Instant to, Instant now) {
        var ended = jdbc.sql("""
                        UPDATE source_assignment SET valid_during = tstzrange(lower(valid_during), :to)
                        WHERE id = :id AND (upper_inf(valid_during) OR upper(valid_during) > :now) AND lower(valid_during) < :to
                        """)
                .param("id", id).param("to", Timestamp.from(to)).param("now", Timestamp.from(now)).update() == 1;
        if (ended) {
            removals.record(Tenant.id(), KIND, id, new State(to));
        }
        return ended;
    }

    void endCurrentOfEntity(UUID entityId, Instant now) {
        endCurrent("entity_id", entityId, now);
    }

    void endCurrentOfSource(UUID sourceId, Instant now) {
        endCurrent("source_id", sourceId, now);
    }

    private void endCurrent(String column, UUID id, Instant now) {
        // An assignment that has not started yet would become empty, so it is removed instead.
        jdbc.sql("DELETE FROM source_assignment WHERE " + column + " = ? AND lower(valid_during) >= ? RETURNING id")
                .params(id, Timestamp.from(now)).query(UUID.class).list()
                .forEach(removed -> removals.record(Tenant.id(), KIND, removed, null));
        jdbc.sql("UPDATE source_assignment SET valid_during = tstzrange(lower(valid_during), :now) WHERE " + column
                        + " = :id AND (upper_inf(valid_during) OR upper(valid_during) > :now) RETURNING id")
                .param("id", id).param("now", Timestamp.from(now)).query(UUID.class).list()
                .forEach(ended -> removals.record(Tenant.id(), KIND, ended, new State(now)));
    }

    @Override
    public String kind() {
        return KIND;
    }

    @Override
    public boolean repeat(Removal removal) {
        var state = removals.state(removal, State.class);
        if (state == null) {
            return jdbc.sql("DELETE FROM source_assignment WHERE id = ?").param(removal.subject()).update() == 1;
        }
        return jdbc.sql("""
                        UPDATE source_assignment SET valid_during = tstzrange(lower(valid_during), :to)
                        WHERE id = :id AND upper(valid_during) IS DISTINCT FROM :to AND lower(valid_during) < :to
                        """)
                .param("id", removal.subject()).param("to", Timestamp.from(state.to())).update() == 1;
    }
}
