package com.utp.geofencing;

import java.util.UUID;

/** Holds identifiers only: a stored event must not outlive an erasure with anything personal in it. */
public record CrossingRecorded(UUID organizationId, UUID crossingId) {
}
