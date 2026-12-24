package com.utp.fleet.internal;

import java.util.UUID;

record EntityView(UUID id, String type, String name, String status, Float speedLimitKmh, Integer offlineAfterMinutes,
        EntityDetails.Vehicle vehicle) {
}
