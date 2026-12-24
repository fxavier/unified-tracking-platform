package com.utp.spike.geofencing.internal;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.locationtech.jts.geom.Point;

@Entity
class Geofence {

    @Id
    private UUID id;

    @Column(nullable = false, length = 120)
    private String name;

    @JdbcTypeCode(SqlTypes.GEOGRAPHY)
    @Column(nullable = false, columnDefinition = "geography(Point,4326)")
    private Point center;

    @Column(nullable = false)
    private float radiusMeters;

    protected Geofence() {
    }

    Geofence(UUID id, String name, Point center, float radiusMeters) {
        this.id = id;
        this.name = name;
        this.center = center;
        this.radiusMeters = radiusMeters;
    }

    public UUID getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public Point getCenter() {
        return center;
    }

    public float getRadiusMeters() {
        return radiusMeters;
    }
}
