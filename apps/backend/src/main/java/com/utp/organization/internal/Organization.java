package com.utp.organization.internal;

import java.time.Instant;
import java.time.ZoneId;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;

@Entity
class Organization {

    enum Status { ACTIVE, SUSPENDED }

    @Id
    private UUID id;
    private String name;
    private String timeZone;
    private int retentionDays = 90;
    @Enumerated(EnumType.STRING)
    private Status status = Status.ACTIVE;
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
        return new OrganizationView(id, name, timeZone, retentionDays, status.name());
    }
}
