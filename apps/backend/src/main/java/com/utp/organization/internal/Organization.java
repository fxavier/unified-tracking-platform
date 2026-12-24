package com.utp.organization.internal;

import java.time.Instant;
import java.time.ZoneId;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import org.hibernate.annotations.DynamicUpdate;

/** Updates only what has changed, so that of two requests at once neither undoes the other. */
@Entity
@DynamicUpdate
class Organization {

    @Id
    private UUID id;
    private String name;
    private String timeZone;
    private int retentionDays = 90;
    // Written only by the statements that suspend and reactivate, so that saving a new name cannot undo them.
    @Column(insertable = false, updatable = false)
    private Instant suspendedAt;
    private Instant createdAt;

    protected Organization() {
    }

    Organization(UUID id, String name, ZoneId timeZone, Instant createdAt) {
        this.id = id;
        this.name = name;
        this.timeZone = timeZone.getId();
        this.createdAt = createdAt;
    }

    void update(String name, ZoneId timeZone, Integer retentionDays) {
        if (name != null) {
            this.name = name;
        }
        if (timeZone != null) {
            this.timeZone = timeZone.getId();
        }
        if (retentionDays != null) {
            this.retentionDays = retentionDays;
        }
    }

    UUID getId() {
        return id;
    }

    OrganizationView toView() {
        return new OrganizationView(id, name, timeZone, retentionDays, suspendedAt == null ? "ACTIVE" : "SUSPENDED");
    }
}
