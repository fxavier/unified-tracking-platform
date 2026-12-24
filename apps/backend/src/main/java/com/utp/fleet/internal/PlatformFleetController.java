package com.utp.fleet.internal;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.utp.fleet.SourceDirectory;
import com.utp.organization.Tenant;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
class PlatformFleetController {

    private final SourceDirectory sources;

    PlatformFleetController(SourceDirectory sources) {
        this.sources = sources;
    }

    /** Answers "is the tracker working?" without any access to the organization's data (ADR-0020). */
    @GetMapping("/api/v1/platform/organizations/{organizationId}/trackers")
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    List<SourceDirectory.LastReport> trackers(@PathVariable UUID organizationId) {
        return Tenant.callAs(organizationId, sources::lastReports);
    }
}
