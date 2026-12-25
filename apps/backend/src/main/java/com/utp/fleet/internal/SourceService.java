package com.utp.fleet.internal;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.utp.audit.Audit;
import com.utp.audit.Removal;
import com.utp.audit.Removals;
import com.utp.audit.RepeatableRemoval;
import com.utp.fleet.EntityAccess;
import com.utp.fleet.SourceDirectory;
import com.utp.fleet.internal.AssignmentRepository.AssignmentView;
import com.utp.fleet.internal.AssignmentRepository.SourceView;
import com.utp.organization.CurrentMember;
import com.utp.organization.NotFoundException;
import com.utp.organization.Tenant;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional
class SourceService implements RepeatableRemoval {

    private static final String KIND = "SOURCE";

    record State(Instant revokedAt) {
    }

    private final TrackingSourceRepository sources;
    private final AssignmentRepository assignments;
    private final EntityService entities;
    private final EntityAccess access;
    private final JdbcClient jdbc;
    private final Audit audit;
    private final Clock clock;
    private final Removals removals;

    SourceService(TrackingSourceRepository sources, AssignmentRepository assignments, EntityService entities,
            EntityAccess access, JdbcClient jdbc, Audit audit, Clock clock, Removals removals) {
        this.removals = removals;
        this.access = access;
        this.sources = sources;
        this.assignments = assignments;
        this.entities = entities;
        this.jdbc = jdbc;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<SourceView> all() {
        var visible = access.visible();
        var canManage = CurrentMember.get().permissions().contains("fleet:manage");
        return assignments.sources(clock.instant()).stream()
                .filter(source -> source.entityId() == null ? canManage : visible.contains(source.entityId())).toList();
    }

    @Transactional(readOnly = true)
    public List<AssignmentView> assignments(UUID sourceId) {
        find(sourceId);
        var visible = access.visible();
        return assignments.ofSource(sourceId).stream().filter(assignment -> visible.contains(assignment.entityId())).toList();
    }

    public UUID register(String externalId, String model) {
        var id = UUID.randomUUID();
        sources.saveAndFlush(new TrackingSource(id, Tenant.id(), externalId, model, clock.instant()));
        // The identifier is unique across organizations. A conflict must not say whose it is.
        // The previous organization may hold positions dated up to the clock tolerance after it revoked the tracker, so
        // another one has it only from then on. Their times never overlap, and an erasure stays within its own.
        var free = jdbc.sql("""
                        INSERT INTO source_directory AS d (provider, external_id, organization_id, source_id) VALUES ('traccar', ?, ?, ?)
                        ON CONFLICT (provider, external_id) DO UPDATE SET organization_id = EXCLUDED.organization_id,
                            source_id = EXCLUDED.source_id, revoked_at = NULL,
                            available_from = CASE WHEN d.organization_id = EXCLUDED.organization_id THEN d.available_from ELSE greatest(CAST(? AS timestamptz), d.revoked_at + make_interval(secs => ?)) END
                        WHERE d.revoked_at IS NOT NULL
                        """)
                .params(externalId, Tenant.id(), id, Timestamp.from(clock.instant()), SourceDirectory.CLOCK_TOLERANCE.toSeconds())
                .update() == 1;
        if (!free) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Conflicts with existing data");
        }
        record("SOURCE_REGISTERED", null);
        return id;
    }

    public void revoke(UUID id) {
        var source = lock(id);
        requireNoneHidden(id);
        source.revoke();
        assignments.endCurrentOfSource(id, clock.instant());
        var now = clock.instant();
        release(id, now);
        removals.record(Tenant.id(), KIND, id, new State(now));
        record("SOURCE_REVOKED", null);
    }

    /** What it records from then on is unknown to UTP, and the tracker can be registered again. */
    private void release(UUID id, Instant at) {
        jdbc.sql("UPDATE source_directory SET revoked_at = ? WHERE source_id = ? AND revoked_at IS NULL")
                .params(Timestamp.from(at), id).update();
    }

    @Override
    public String kind() {
        return KIND;
    }

    /** Its assignment has an entry of its own. */
    @Override
    public boolean repeat(Removal removal) {
        release(removal.subject(), removals.state(removal, State.class).revokedAt());
        return jdbc.sql("UPDATE tracking_source SET status = 'REVOKED' WHERE id = ? AND status = 'ACTIVE'").param(removal.subject()).update() == 1;
    }

    public UUID assign(UUID sourceId, UUID entityId, Instant from) {
        if (!lock(sourceId).isActive() || !entities.find(entityId).isActive()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The tracker is revoked or the entity is archived");
        }
        var id = UUID.randomUUID();
        var start = from == null ? clock.instant() : from;
        // Never before this organization had the tracker: an erasure deletes from Traccar for the whole assignment,
        // which would reach what another organization recorded.
        var availableFrom = jdbc.sql("SELECT available_from FROM source_directory WHERE source_id = ? AND available_from IS NOT NULL")
                .param(sourceId).query(Timestamp.class).optional().map(Timestamp::toInstant);
        assignments.add(id, sourceId, entityId, availableFrom.filter(start::isBefore).orElse(start));
        record("SOURCE_ASSIGNED", entityId);
        return id;
    }

    public void endAssignment(UUID sourceId, UUID assignmentId, Instant to) {
        // Or an end in the future could reopen what a revocation at the same moment has just ended.
        lock(sourceId);
        var assignment = assignments(sourceId).stream().filter(a -> a.id().equals(assignmentId)).findFirst()
                .orElseThrow(() -> new NotFoundException(assignmentId));
        if (!assignments.end(assignmentId, to == null ? clock.instant() : to, clock.instant())) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The assignment has already ended or starts later");
        }
        record("SOURCE_UNASSIGNED", assignment.entityId());
    }

    /** The tracker may be free now but planned for an entity that the member cannot see. */
    private void requireNoneHidden(UUID id) {
        var visible = access.visible();
        var now = clock.instant();
        if (assignments.ofSource(id).stream().anyMatch(assignment -> !visible.contains(assignment.entityId())
                && (assignment.to() == null || assignment.to().isAfter(now)))) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This tracker also concerns entities you cannot see");
        }
    }

    private TrackingSource find(UUID id) {
        requireVisible(id);
        return sources.findById(id).orElseThrow();
    }

    /** Must be the first to load the tracker in the transaction, so that it is read as it is after the wait. */
    private TrackingSource lock(UUID id) {
        requireVisible(id);
        return sources.findWithLockById(id).orElseThrow();
    }

    private void requireVisible(UUID id) {
        if (all().stream().noneMatch(source -> source.id().equals(id))) {
            throw new NotFoundException(id);
        }
    }

    private void record(String action, UUID entityId) {
        audit.record(Tenant.id(), CurrentMember.get().userId(), action, entityId);
    }
}
