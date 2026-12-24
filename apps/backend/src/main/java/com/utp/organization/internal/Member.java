package com.utp.organization.internal;

import java.io.Serializable;
import java.time.Instant;
import java.util.UUID;

import com.utp.organization.Role;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.IdClass;
import org.hibernate.annotations.DynamicUpdate;

/** A member, or someone invited to become one. Updates only what has changed, so that of two requests at once neither undoes the other. */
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
    // Set until the person has accepted. Their identifier must not reach the administrator before that.
    private UUID invitedPersonId;
    private String invitedEmail;
    private String invitedName;
    private Instant invitedUntil;
    private String invitationKey;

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

    void invite(Invitations.Invitation invitation, Instant until) {
        role = invitation.role();
        allEntities = invitation.allEntities();
        invitedPersonId = invitation.personId();
        invitedEmail = invitation.email();
        invitedName = invitation.name();
        invitedUntil = until;
        invitationKey = invitation.key();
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

    boolean isInvited() {
        return invitedUntil != null;
    }

    UUID getInvitedPersonId() {
        return invitedPersonId;
    }

    String getInvitedEmail() {
        return invitedEmail;
    }

    String getInvitedName() {
        return invitedName;
    }

    /** Null for a member. */
    Instant getInvitedUntil() {
        return invitedUntil;
    }

    /** Must not reach anyone but the invited person, and them only by email. */
    String getInvitationKey() {
        return invitationKey;
    }
}
