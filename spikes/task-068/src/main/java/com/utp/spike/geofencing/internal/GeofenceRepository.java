package com.utp.spike.geofencing.internal;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.NativeQuery;
import org.springframework.data.repository.query.Param;

interface GeofenceRepository extends JpaRepository<Geofence, UUID> {

    @NativeQuery("""
            SELECT * FROM geofence
            WHERE ST_DWithin(center, CAST(ST_SetSRID(ST_MakePoint(:longitude, :latitude), 4326) AS geography), radius_meters)
            ORDER BY name
            """)
    List<Geofence> findContaining(@Param("latitude") double latitude, @Param("longitude") double longitude);
}
