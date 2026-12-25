package com.utp.organization;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import com.utp.audit.Removal;
import com.utp.audit.Removals;
import com.utp.audit.RepeatableRemoval;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** Keeps in the list of removals what each member may see, so that a restored database gives nobody more (ADR-0022). */
@Component
public class MemberAccess implements RepeatableRemoval {

    private static final String KIND = "MEMBER";

    record Entity(UUID entityId, Instant expiresAt) {
    }

    /** @param entities which ones, for a member who may not see all */
    record State(boolean invited, Role role, boolean allEntities, Set<Entity> entities) {
    }

    private record Row(UUID userId, boolean invited, Role role, boolean allEntities) {
    }

    private final JdbcClient jdbc;
    private final Removals removals;
    private final IdentityProvider identities;

    MemberAccess(JdbcClient jdbc, Removals removals, IdentityProvider identities) {
        this.jdbc = jdbc;
        this.removals = removals;
        this.identities = identities;
    }

    /**
     * Taken before a member is read, so that changes, removals and acceptances run one after another: two at once can
     * neither leave no administrator nor combine into what neither asked for. One lock for all of them cannot deadlock,
     * and this strength lets rows that refer to the organization be added meanwhile.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void lock() {
        jdbc.sql("SELECT id FROM organization WHERE id = ? FOR NO KEY UPDATE").param(Tenant.id()).query(UUID.class).optional();
    }

    /** Changes which entities someone may see. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void changeEntities(UUID userId, Runnable change) {
        lock();
        change.run();
        jdbc.sql("SELECT coalesce(invited_person_id, user_id) FROM member WHERE user_id = ?").param(userId).query(UUID.class)
                .optional().ifPresent(this::record);
    }

    /**
     * Call it after every change, with the lock.
     *
     * @param personId the person's own identifier, also while they are only invited: they stay the same when they accept
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(UUID personId) {
        removals.record(Tenant.id(), KIND, personId, row(personId).map(this::state).orElse(null));
    }

    private Optional<Row> row(UUID personId) {
        return jdbc.sql("""
                        SELECT user_id, invited_until IS NOT NULL AS invited, role, all_entities FROM member
                        WHERE user_id = :person OR invited_person_id = :person
                        """)
                .param("person", personId).query(Row.class).optional();
    }

    private State state(Row row) {
        return new State(row.invited(), row.role(), row.allEntities(),
                jdbc.sql("SELECT entity_id, expires_at FROM member_entity_access WHERE user_id = ?").param(row.userId()).query(Entity.class).set());
    }

    @Override
    public String kind() {
        return KIND;
    }

    /** Someone who is not in the restored database has to be invited again. */
    @Override
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean repeat(Removal removal) {
        var person = removal.subject();
        var wanted = removals.state(removal, State.class);
        var row = row(person);
        // Someone who left and was invited again is not a member until they accept, and that invitation is lost.
        if (wanted == null || wanted.invited() && row.isPresent() && !row.get().invited()) {
            row.ifPresent(member -> jdbc.sql("DELETE FROM member WHERE user_id = ?").param(member.userId()).update());
            identities.removeFromOrganization(Tenant.id(), person);
            return row.isPresent();
        }
        if (row.isEmpty()) {
            return false;
        }
        var existing = jdbc.sql("SELECT id FROM tracked_entity").query(UUID.class).set();
        var state = new State(row.get().invited(), wanted.role(), wanted.allEntities(),
                wanted.entities().stream().filter(entity -> existing.contains(entity.entityId())).collect(Collectors.toSet()));
        if (state.equals(state(row.get()))) {
            return false;
        }
        if (state.role() == Role.ADMIN && !state.invited() && identities.find(person).isPresent()) {
            identities.requireSecondFactor(person);
        }
        var userId = row.get().userId();
        jdbc.sql("UPDATE member SET role = ?, all_entities = ? WHERE user_id = ?").params(state.role().name(), state.allEntities(), userId).update();
        jdbc.sql("DELETE FROM member_entity_access WHERE user_id = ?").param(userId).update();
        for (var entity : state.entities()) {
            jdbc.sql("INSERT INTO member_entity_access (organization_id, user_id, entity_id, expires_at) VALUES (?, ?, ?, ?)")
                    .params(Tenant.id(), userId, entity.entityId(), entity.expiresAt() == null ? null : Timestamp.from(entity.expiresAt())).update();
        }
        return true;
    }
}
