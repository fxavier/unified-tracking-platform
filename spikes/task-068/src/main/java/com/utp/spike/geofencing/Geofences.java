package com.utp.spike.geofencing;

import java.util.List;

public interface Geofences {

    GeofenceView createCircle(String name, double latitude, double longitude, float radiusMeters);

    List<GeofenceView> findContaining(double latitude, double longitude);
}
