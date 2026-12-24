package com.utp.fleet;

import java.sql.Timestamp;
import java.time.Clock;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

import com.utp.organization.CurrentMember;
import com.utp.organization.NotFoundException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Which vehicles and assets the current member may see. Every endpoint that shows one must ask. */
@Component
@Transactional(readOnly = true)
public class EntityAccess {

    private final JdbcClient jdbc;
    private final Clock clock;

    EntityAccess(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    public Set<UUID> visible() {
        var member = CurrentMember.get();
        return visibleTo(member.userId(), member.allEntities());
    }

    public Set<UUID> visibleTo(UUID userId, boolean allEntities) {
        return new HashSet<>((allEntities
                ? jdbc.sql("SELECT id FROM tracked_entity")
                : jdbc.sql("SELECT entity_id FROM member_entity_access WHERE user_id = ? AND (expires_at IS NULL OR expires_at > ?)")
                        .param(userId).param(Timestamp.from(clock.instant())))
                .query(UUID.class).list());
    }

    public void requireVisible(UUID entityId) {
        if (!visible().contains(entityId)) {
            throw new NotFoundException(entityId);
        }
    }
}
