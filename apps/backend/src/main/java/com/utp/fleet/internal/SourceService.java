package com.utp.fleet.internal;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.utp.audit.Audit;
import com.utp.fleet.EntityAccess;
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
class SourceService {

    private final TrackingSourceRepository sources;
    private final AssignmentRepository assignments;
    private final EntityService entities;
    private final EntityAccess access;
    private final JdbcClient jdbc;
    private final Audit audit;
    private final Clock clock;

    SourceService(TrackingSourceRepository sources, AssignmentRepository assignments, EntityService entities,
            EntityAccess access, JdbcClient jdbc, Audit audit, Clock clock) {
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
        var canManage = CurrentMember.get().role().permissions().contains("fleet:manage");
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
        jdbc.sql("INSERT INTO source_directory (provider, external_id, organization_id, source_id) VALUES ('traccar', ?, ?, ?)")
                .params(externalId, Tenant.id(), id).update();
        record("SOURCE_REGISTERED", null);
        return id;
    }

    public void revoke(UUID id) {
        find(id).revoke();
        assignments.endCurrentOfSource(id, clock.instant());
        // From now on its positions are unknown to UTP, and the tracker can be registered again.
        jdbc.sql("DELETE FROM source_directory WHERE source_id = ?").param(id).update();
        record("SOURCE_REVOKED", null);
    }

    public UUID assign(UUID sourceId, UUID entityId, Instant from) {
        if (!find(sourceId).isActive() || !entities.find(entityId).isActive()) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The tracker is revoked or the entity is archived");
        }
        var id = UUID.randomUUID();
        assignments.add(id, sourceId, entityId, from == null ? clock.instant() : from);
        record("SOURCE_ASSIGNED", entityId);
        return id;
    }

    public void endAssignment(UUID sourceId, UUID assignmentId, Instant to) {
        var assignment = assignments(sourceId).stream().filter(a -> a.id().equals(assignmentId)).findFirst()
                .orElseThrow(() -> new NotFoundException(assignmentId));
        if (!assignments.end(assignmentId, to == null ? clock.instant() : to)) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "The assignment has already ended or starts later");
        }
        record("SOURCE_UNASSIGNED", assignment.entityId());
    }

    private TrackingSource find(UUID id) {
        if (all().stream().noneMatch(source -> source.id().equals(id))) {
            throw new NotFoundException(id);
        }
        return sources.findById(id).orElseThrow();
    }

    private void record(String action, UUID entityId) {
        audit.record(Tenant.id(), CurrentMember.get().userId(), action, entityId);
    }
}
