package com.utp.geofencing.internal;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.utp.geofencing.ActiveHours;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * What a member enters about a geofence. It is either a circle or a polygon, whose last point joins the first. Alerts
 * are off unless asked for.
 */
record GeofenceDetails(@NotBlank @Size(max = 120) String name, @Valid Circle circle,
        @Size(min = 3, max = 500) List<@NotNull @Valid Point> polygon, boolean active, @NotNull Set<@NotNull UUID> entityIds,
        Boolean alertOnEntry, Boolean alertOnExit, @Valid ActiveHours activeHours) {

    GeofenceDetails {
        alertOnEntry = Boolean.TRUE.equals(alertOnEntry);
        alertOnExit = Boolean.TRUE.equals(alertOnExit);
    }

    record Point(@Min(-90) @Max(90) double latitude, @Min(-180) @Max(180) double longitude) {
    }

    record Circle(@NotNull @Valid Point center, @Min(50) @Max(100_000) float radiusMeters) {
    }

    @AssertTrue(message = "must be either a circle or a polygon")
    boolean isOneShape() {
        return (circle == null) != (polygon == null);
    }
}
