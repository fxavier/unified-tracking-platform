package com.utp.spike.geofencing;

import java.util.UUID;

public record GeofenceView(UUID id, String name, double latitude, double longitude, float radiusMeters) {
}
