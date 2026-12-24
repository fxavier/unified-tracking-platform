package com.utp.fleet.internal;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;

@Entity
class TrackingSource {

    enum Status { ACTIVE, REVOKED }

    @Id
    private UUID id;
    private UUID organizationId;
    private String externalId;
    private String model;
    @Enumerated(EnumType.STRING)
    private Status status = Status.ACTIVE;
    private Instant createdAt;
    private Instant revokedAt;

    protected TrackingSource() {
    }

    TrackingSource(UUID id, UUID organizationId, String externalId, String model, Instant createdAt) {
        this.id = id;
        this.organizationId = organizationId;
        this.externalId = externalId;
        this.model = model;
        this.createdAt = createdAt;
    }

    void revoke(Instant at) {
        status = Status.REVOKED;
        if (revokedAt == null) {
            revokedAt = at;
        }
    }

    boolean isActive() {
        return status == Status.ACTIVE;
    }
}
