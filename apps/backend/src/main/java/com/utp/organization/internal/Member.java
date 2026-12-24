package com.utp.organization.internal;

import java.io.Serializable;
import java.util.UUID;

import com.utp.organization.Role;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;

@Entity
@IdClass(Member.Key.class)
class Member {

    record Key(UUID organizationId, UUID userId) implements Serializable {
    }

    @Id
    private UUID organizationId;
    @Id
    private UUID userId;
    @Enumerated(EnumType.STRING)
    private Role role;
    private boolean allEntities;

    protected Member() {
    }

    Member(UUID organizationId, UUID userId, Role role, boolean allEntities) {
        this.organizationId = organizationId;
        this.userId = userId;
        this.role = role;
        this.allEntities = allEntities;
    }

    UUID getUserId() {
        return userId;
    }

    Role getRole() {
        return role;
    }

    boolean isAllEntities() {
        return allEntities;
    }
}
