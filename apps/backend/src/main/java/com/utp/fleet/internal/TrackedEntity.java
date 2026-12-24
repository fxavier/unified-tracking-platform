package com.utp.fleet.internal;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.MapsId;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;
import org.hibernate.annotations.DynamicUpdate;

/** Updates only what has changed, so that of two requests at once neither undoes the other. */
@Entity
@DynamicUpdate
class TrackedEntity {

    enum Type { VEHICLE, ASSET }

    enum Status { ACTIVE, ARCHIVED }

    @Id
    private UUID id;
    private UUID organizationId;
    @Enumerated(EnumType.STRING)
    private Type type;
    private String name;
    @Enumerated(EnumType.STRING)
    private Status status = Status.ACTIVE;
    private Float speedLimitKmh;
    private Integer offlineAfterMinutes;
    private Instant createdAt;
    @OneToOne(mappedBy = "entity", cascade = CascadeType.ALL)
    private Vehicle vehicle;

    protected TrackedEntity() {
    }

    TrackedEntity(UUID id, UUID organizationId, EntityDetails details, Instant createdAt) {
        this.id = id;
        this.organizationId = organizationId;
        this.type = details.vehicle() == null ? Type.ASSET : Type.VEHICLE;
        this.createdAt = createdAt;
        if (type == Type.VEHICLE) {
            this.vehicle = new Vehicle(this);
        }
        update(details);
    }

    void update(EntityDetails details) {
        name = details.name();
        speedLimitKmh = details.speedLimitKmh();
        offlineAfterMinutes = details.offlineAfterMinutes();
        if (vehicle != null) {
            vehicle.plate = details.vehicle().plate().strip().toUpperCase();
            vehicle.make = details.vehicle().make();
            vehicle.model = details.vehicle().model();
        }
    }

    void archive() {
        status = Status.ARCHIVED;
    }

    void unarchive() {
        status = Status.ACTIVE;
    }

    UUID getId() {
        return id;
    }

    Type getType() {
        return type;
    }

    boolean isActive() {
        return status == Status.ACTIVE;
    }

    EntityView toView() {
        return new EntityView(id, type.name(), name, status.name(), speedLimitKmh, offlineAfterMinutes,
                vehicle == null ? null : new EntityDetails.Vehicle(vehicle.plate, vehicle.make, vehicle.model));
    }

    @Entity(name = "Vehicle")
    @Table(name = "vehicle_details")
    static class Vehicle {

        @Id
        private UUID entityId;
        @MapsId
        @OneToOne
        private TrackedEntity entity;
        private UUID organizationId;
        private String plate;
        private String make;
        private String model;

        protected Vehicle() {
        }

        Vehicle(TrackedEntity entity) {
            this.entity = entity;
            this.organizationId = entity.organizationId;
        }
    }
}
