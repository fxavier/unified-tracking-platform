package com.utp.organization;

import java.util.Set;

public enum Role {
    ADMIN(Set.of("organization:read", "organization:update", "members:manage", "fleet:read", "fleet:manage",
            "tracking:read", "tracking:read_history", "geofence:read", "geofence:manage", "alerts:read",
            "alerts:manage", "reports:read", "reports:export", "audit:read", "privacy:manage")),
    MANAGER(Set.of("organization:read", "fleet:read", "fleet:manage", "tracking:read", "tracking:read_history",
            "geofence:read", "geofence:manage", "alerts:read", "alerts:manage", "reports:read", "reports:export")),
    OPERATOR(Set.of("fleet:read", "tracking:read", "geofence:read", "alerts:read", "alerts:manage")),
    VIEWER(Set.of("fleet:read", "tracking:read"));

    private final Set<String> permissions;

    Role(Set<String> permissions) {
        this.permissions = permissions;
    }

    /** @param chosen what was set for the member, or null when nothing was */
    public boolean wantsAlertEmails(Boolean chosen) {
        return permissions.contains("alerts:read") && (chosen != null ? chosen : this == ADMIN || this == MANAGER);
    }

    public Set<String> permissions() {
        return permissions;
    }
}
