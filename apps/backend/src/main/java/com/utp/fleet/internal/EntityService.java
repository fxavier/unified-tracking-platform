package com.utp.fleet.internal;

import java.time.Clock;
import java.util.List;
import java.util.UUID;

import com.utp.audit.Audit;
import com.utp.fleet.EntityAccess;
import com.utp.fleet.EntityInUse;
import com.utp.fleet.EntityUnarchived;
import com.utp.organization.CurrentMember;
import com.utp.organization.NotFoundException;
import com.utp.organization.Tenant;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
@Transactional
class EntityService {

    private final TrackedEntityRepository entities;
    private final AssignmentRepository assignments;
    private final EntityAccess access;
    private final JdbcClient jdbc;
    private final List<EntityInUse> inUse;
    private final Audit audit;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    EntityService(TrackedEntityRepository entities, AssignmentRepository assignments, EntityAccess access,
            JdbcClient jdbc, List<EntityInUse> inUse, Audit audit, ApplicationEventPublisher events, Clock clock) {
        this.events = events;
        this.inUse = inUse;
        this.access = access;
        this.jdbc = jdbc;
        this.entities = entities;
        this.assignments = assignments;
        this.audit = audit;
        this.clock = clock;
    }

    @Transactional(readOnly = true)
    public List<EntityView> all() {
        var visible = access.visible();
        return entities.findAllByOrderByName().stream().filter(entity -> visible.contains(entity.getId())).map(TrackedEntity::toView).toList();
    }

    @Transactional(readOnly = true)
    public EntityView get(UUID id) {
        return find(id).toView();
    }

    public EntityView create(EntityDetails details) {
        var id = UUID.randomUUID();
        var entity = entities.saveAndFlush(new TrackedEntity(id, Tenant.id(), details, clock.instant()));
        if (!CurrentMember.get().allEntities()) {
            // Otherwise a limited member could not see what they just created.
            jdbc.sql("INSERT INTO member_entity_access (organization_id, user_id, entity_id) VALUES (?, ?, ?)")
                    .params(Tenant.id(), CurrentMember.get().userId(), id).update();
        }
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
        var entity = lock(id);
        entity.archive();
        assignments.endCurrentOfEntity(id, clock.instant());
        record("ENTITY_ARCHIVED", id);
        return entity.toView();
    }

    /** Does nothing to an entity in use, so that asking twice does not take off a tracker assigned in between. */
    public EntityView unarchive(UUID id) {
        var entity = lock(id);
        if (entity.isActive()) {
            return entity.toView();
        }
        entity.unarchive();
        // A tracker assigned at the very moment of archiving may still be on it.
        assignments.endCurrentOfEntity(id, clock.instant());
        events.publishEvent(new EntityUnarchived(id));
        record("ENTITY_UNARCHIVED", id);
        return entity.toView();
    }

    /** Removes the entity itself. Its positions have to be erased first, so that nothing personal goes by accident or stays behind. */
    public void delete(UUID id) {
        // Before the locks that hasData takes, in the same order as unarchive.
        var entity = lock(id);
        if (inUse.stream().anyMatch(holder -> holder.hasData(id))) {
            throw new ResponseStatusException(HttpStatus.CONFLICT, "Erase the positions of this entity first");
        }
        entities.delete(entity);
        entities.flush();
        record("ENTITY_DELETED", id);
    }

    TrackedEntity find(UUID id) {
        access.requireVisible(id);
        return entities.findById(id).orElseThrow(() -> new NotFoundException(id));
    }

    /** Must be the first to load the entity in the transaction, so that it is read as it is after the wait. */
    private TrackedEntity lock(UUID id) {
        access.requireVisible(id);
        return entities.findWithLockById(id).orElseThrow(() -> new NotFoundException(id));
    }

    private void record(String action, UUID id) {
        audit.record(Tenant.id(), CurrentMember.get().userId(), action, id);
    }
}
