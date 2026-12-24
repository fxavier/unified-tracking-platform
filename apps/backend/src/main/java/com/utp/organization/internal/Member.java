package com.utp.organization.internal;

import java.io.Serializable;
import java.util.UUID;

import com.utp.organization.Role;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import org.hibernate.annotations.DynamicUpdate;

/** Updates only what has changed, so that of two requests at once neither undoes the other. */
@Entity
@DynamicUpdate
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
    private Boolean alertEmails;

    protected Member() {
    }

    Member(UUID organizationId, UUID userId, Role role, boolean allEntities) {
        this.organizationId = organizationId;
        this.userId = userId;
        this.role = role;
        this.allEntities = allEntities;
    }

    void change(Role newRole, Boolean newAllEntities) {
        // An administrator always sees everything, but nobody chose that for what comes after.
        var chosen = role != Role.ADMIN && allEntities;
        role = newRole == null ? role : newRole;
        allEntities = role == Role.ADMIN || (newAllEntities == null ? chosen : newAllEntities);
    }

    void setAlertEmails(boolean wanted) {
        alertEmails = wanted;
    }

    boolean wantsAlertEmails() {
        return role.wantsAlertEmails(alertEmails);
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
