package com.utp.fleet.internal;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.utp.audit.Audit;
import com.utp.fleet.EntityAccess;
import com.utp.organization.CurrentMember;
import com.utp.organization.MemberAccess;
import com.utp.organization.NotFoundException;
import com.utp.organization.Organizations;
import com.utp.organization.Tenant;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/members/{userId}/entity-access")
class EntityAccessController {

    record Access(@NotNull UUID entityId, Instant expiresAt) {
    }

    private final JdbcClient jdbc;
    private final EntityAccess access;
    private final Organizations organizations;
    private final Audit audit;
    private final MemberAccess members;

    EntityAccessController(JdbcClient jdbc, EntityAccess access, Organizations organizations, Audit audit, MemberAccess members) {
        this.members = members;
        this.organizations = organizations;
        this.jdbc = jdbc;
        this.access = access;
        this.audit = audit;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('members:manage')")
    @Transactional(readOnly = true)
    public List<Access> get(@PathVariable UUID userId) {
        requireMember(userId);
        return jdbc.sql("SELECT entity_id, expires_at FROM member_entity_access WHERE user_id = ?")
                .param(userId).query(Access.class).list();
    }

    @PutMapping
    @PreAuthorize("hasAuthority('members:manage')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void replace(@PathVariable UUID userId, @RequestBody List<@Valid Access> entities) {
        members.changeEntities(userId, () -> {
            // With the lock, because someone invited has another identifier once they accept.
            requireMember(userId);
            jdbc.sql("DELETE FROM member_entity_access WHERE user_id = ?").param(userId).update();
            for (var entity : entities) {
                access.requireVisible(entity.entityId());
                jdbc.sql("INSERT INTO member_entity_access (organization_id, user_id, entity_id, expires_at) VALUES (?, ?, ?, ?)")
                        .params(Tenant.id(), userId, entity.entityId(),
                                entity.expiresAt() == null ? null : Timestamp.from(entity.expiresAt()))
                        .update();
            }
        });
        audit.record(Tenant.id(), CurrentMember.get().userId(), "MEMBER_ACCESS_CHANGED");
    }

    private void requireMember(UUID userId) {
        if (!organizations.isMember(userId)) {
            throw new NotFoundException(userId);
        }
    }
}
