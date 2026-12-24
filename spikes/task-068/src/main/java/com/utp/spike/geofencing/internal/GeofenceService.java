package com.utp.spike.geofencing.internal;

import java.util.List;
import java.util.UUID;

import com.utp.spike.geofencing.GeofenceView;
import com.utp.spike.geofencing.Geofences;
import org.locationtech.jts.geom.Coordinate;
import org.locationtech.jts.geom.GeometryFactory;
import org.locationtech.jts.geom.PrecisionModel;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class GeofenceService implements Geofences {

    private static final GeometryFactory WGS84 = new GeometryFactory(new PrecisionModel(), 4326);

    private final GeofenceRepository repository;
    private final GeofenceMapper mapper;

    GeofenceService(GeofenceRepository repository, GeofenceMapper mapper) {
        this.repository = repository;
        this.mapper = mapper;
    }

    @Override
    @Transactional
    public GeofenceView createCircle(String name, double latitude, double longitude, float radiusMeters) {
        var center = WGS84.createPoint(new Coordinate(longitude, latitude));
        return mapper.toView(repository.save(new Geofence(UUID.randomUUID(), name, center, radiusMeters)));
    }

    @Override
    @Transactional(readOnly = true)
    public List<GeofenceView> findContaining(double latitude, double longitude) {
        return repository.findContaining(latitude, longitude).stream().map(mapper::toView).toList();
    }
}
