package com.utp;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.TreeMap;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;

class EndpointSecurityTests extends HttpTest {

    private static final String ANYONE = "permitAll()";
    private static final String SIGNED_IN = "isAuthenticated()";
    private static final String PLATFORM_ADMINISTRATOR = "hasRole('PLATFORM_ADMIN')";

    /** Specification §7, and below that what tickets have added since. Which role has which permission: MemberTests. */
    private static final Map<String, String> EXPECTED = Map.ofEntries(
            Map.entry("GET /api/v1/platform/organizations", PLATFORM_ADMINISTRATOR),
            Map.entry("POST /api/v1/platform/organizations", PLATFORM_ADMINISTRATOR),
            Map.entry("GET /api/v1/organization", permission("organization:read")),
            Map.entry("PATCH /api/v1/organization", permission("organization:update")),
            Map.entry("GET /api/v1/members", permission("members:manage")),
            Map.entry("POST /api/v1/members", permission("members:manage")),
            Map.entry("PATCH /api/v1/members/{userId}", permission("members:manage")),
            Map.entry("DELETE /api/v1/members/{userId}", permission("members:manage")),
            Map.entry("GET /api/v1/entities", permission("fleet:read")),
            Map.entry("POST /api/v1/entities", permission("fleet:manage")),
            Map.entry("GET /api/v1/entities/{id}", permission("fleet:read")),
            Map.entry("PUT /api/v1/entities/{id}", permission("fleet:manage")),
            Map.entry("GET /api/v1/sources", permission("fleet:read")),
            Map.entry("POST /api/v1/sources", permission("fleet:manage")),
            Map.entry("POST /api/v1/sources/{id}/revoke", permission("fleet:manage")),
            Map.entry("POST /api/v1/sources/{id}/assignments", permission("fleet:manage")),
            Map.entry("GET /api/v1/tracking/latest", permission("tracking:read")),
            Map.entry("GET /api/v1/tracking/entities/{id}/history", permission("tracking:read_history")),
            Map.entry("GET /api/v1/geofences", permission("geofence:read")),
            Map.entry("POST /api/v1/geofences", permission("geofence:manage")),
            Map.entry("PUT /api/v1/geofences/{id}", permission("geofence:manage")),
            Map.entry("DELETE /api/v1/geofences/{id}", permission("geofence:manage")),
            Map.entry("GET /api/v1/alerts", permission("alerts:read")),
            Map.entry("POST /api/v1/alerts/{id}/acknowledge", permission("alerts:manage")),
            Map.entry("GET /api/v1/reports/trips", permission("reports:read")),
            Map.entry("POST /api/v1/exports", permission("reports:export")),
            Map.entry("GET /api/v1/audit-events", permission("audit:read")),
            Map.entry("POST /api/v1/entities/{id}/erasure", permission("privacy:manage")),
            // Checks Traccar's secret instead.
            Map.entry("POST /internal/ingest/traccar", ANYONE),

            Map.entry("GET /api/v1/me", SIGNED_IN),
            // Only one's own invitation.
            Map.entry("POST /api/v1/invitations/{organizationId}", SIGNED_IN),
            Map.entry("DELETE /api/v1/invitations/{organizationId}", SIGNED_IN),
            Map.entry("POST /api/v1/platform/organizations/{id}/administrator", PLATFORM_ADMINISTRATOR),
            Map.entry("GET /api/v1/members/{userId}/entity-access", permission("members:manage")),
            Map.entry("PUT /api/v1/members/{userId}/entity-access", permission("members:manage")),
            Map.entry("GET /api/v1/my-settings", permission("alerts:read")),
            Map.entry("PUT /api/v1/my-settings", permission("alerts:read")),
            Map.entry("POST /api/v1/entities/{id}/archive", permission("fleet:manage")),
            Map.entry("POST /api/v1/entities/{id}/unarchive", permission("fleet:manage")),
            Map.entry("DELETE /api/v1/entities/{id}", permission("privacy:manage")),
            Map.entry("GET /api/v1/erasures", permission("privacy:manage")),
            Map.entry("GET /api/v1/sources/{id}/assignments", permission("fleet:read")),
            Map.entry("POST /api/v1/sources/{id}/assignments/{assignmentId}/end", permission("fleet:manage")),
            Map.entry("GET /api/v1/tracking/quarantine", permission("fleet:manage")),
            Map.entry("GET /api/v1/crossings", permission("geofence:read")),
            // The link itself is the secret, and expires.
            Map.entry("GET /api/v1/downloads/{organizationId}/{token}", ANYONE),
            // Only an administrator grants support access.
            Map.entry("GET /api/v1/support-access", permission("organization:update")),
            Map.entry("POST /api/v1/support-access", permission("organization:update")),
            Map.entry("DELETE /api/v1/support-access", permission("organization:update")),
            Map.entry("POST /api/v1/platform/organizations/{id}/suspension", PLATFORM_ADMINISTRATOR),
            Map.entry("DELETE /api/v1/platform/organizations/{id}/suspension", PLATFORM_ADMINISTRATOR),
            Map.entry("GET /api/v1/platform/organizations/{organizationId}/trackers", PLATFORM_ADMINISTRATOR),
            Map.entry("POST /api/v1/platform/organizations/{organizationId}/exports", PLATFORM_ADMINISTRATOR),
            Map.entry("POST /api/v1/platform/organizations/{organizationId}/erasures", PLATFORM_ADMINISTRATOR));

    @Test
    void everyEndpointIsOpenToExactlyWhomItShouldBe(@Autowired @Qualifier("requestMappingHandlerMapping") RequestMappingHandlerMapping mapping) {
        var actual = new TreeMap<String, String>();
        mapping.getHandlerMethods().forEach((endpoint, method) -> {
            if (method.getBeanType().getPackageName().startsWith("com.utp")) {
                var rule = method.getMethodAnnotation(PreAuthorize.class);
                // One without a method answers to all of them, and so matches nothing below.
                for (var path : endpoint.getPatternValues()) {
                    var methods = endpoint.getMethodsCondition().getMethods();
                    if (methods.isEmpty()) {
                        actual.put("ANY " + path, rule == null ? "nothing" : rule.value());
                    }
                    methods.forEach(verb -> actual.put(verb + " " + path, rule == null ? "nothing" : rule.value()));
                }
            }
        });

        assertThat(actual).containsExactlyInAnyOrderEntriesOf(EXPECTED);
    }

    private static String permission(String name) {
        return "hasAuthority('" + name + "')";
    }
}
