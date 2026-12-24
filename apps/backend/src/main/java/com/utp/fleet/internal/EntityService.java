package com.utp.fleet.internal;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import com.utp.audit.Audit;
import com.utp.organization.CurrentMember;
import com.utp.organization.NotFoundException;
import com.utp.organization.Tenant;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional
class EntityService {

    private final TrackedEntityRepository entities;
    private final AssignmentRepository assignments;
    private final Audit audit;
    private final Clock clock;

    EntityService(TrackedEntityRepository entities, AssignmentRepository assignments, Audit audit, Clock clock) {
        this.entities = entities;
        this.assignments = assignments;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<EntityView> all() {
        return entities.findAllByOrderByName().stream().map(TrackedEntity::toView).toList();
    }

    @Transactional(readOnly = true)
    public EntityView get(UUID id) {
        return find(id).toView();
    }

    public EntityView create(EntityDetails details) {
        var id = UUID.randomUUID();
        var entity = entities.saveAndFlush(new TrackedEntity(id, Tenant.id(), details, clock.instant()));
        record("ENTITY_CREATED", id);
        return entity.toView();
    }

    public EntityView update(UUID id, EntityDetails details) {
        var entity = find(id);
        if ((entity.getType() == TrackedEntity.Type.VEHICLE) != (details.vehicle() != null)) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "A vehicle needs vehicle details and an asset has none");
        }
        entity.update(details);
        entities.flush();
        record("ENTITY_UPDATED", id);
        return entity.toView();
    }

    public EntityView archive(UUID id) {
        var entity = find(id);
        entity.archive();
        assignments.endCurrentOfEntity(id, clock.instant());
        record("ENTITY_ARCHIVED", id);
        return entity.toView();
    }

    TrackedEntity find(UUID id) {
        return entities.findById(id).orElseThrow(() -> new NotFoundException(id));
    }

    private void record(String action, UUID id) {
        audit.record(Tenant.id(), CurrentMember.get().userId(), action, id);
    }
}
