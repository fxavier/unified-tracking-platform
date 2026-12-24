package com.utp.geofencing.internal;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.utp.audit.Page;
import com.utp.fleet.EntityAccess;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class GeofenceController {

    record Crossing(UUID id, UUID geofenceId, String geofenceName, UUID entityId, String transition, Instant occurredAt) {
    }

    private final GeofenceService service;
    private final EntityAccess access;
    private final JdbcClient jdbc;

    GeofenceController(GeofenceService service, EntityAccess access, JdbcClient jdbc) {
        this.service = service;
        this.access = access;
        this.jdbc = jdbc;
    }

    @GetMapping("/geofences")
    @PreAuthorize("hasAuthority('geofence:read')")
    List<GeofenceService.GeofenceView> all() {
        return service.all();
    }

    @PostMapping("/geofences")
    @PreAuthorize("hasAuthority('geofence:manage')")
    @ResponseStatus(HttpStatus.CREATED)
    Map<String, UUID> create(@Valid @RequestBody GeofenceDetails details) {
        return Map.of("id", service.create(details));
    }

    @PutMapping("/geofences/{id}")
    @PreAuthorize("hasAuthority('geofence:manage')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void update(@PathVariable UUID id, @Valid @RequestBody GeofenceDetails details) {
        service.update(id, details);
    }

    @DeleteMapping("/geofences/{id}")
    @PreAuthorize("hasAuthority('geofence:manage')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable UUID id) {
        service.delete(id);
    }

    @GetMapping("/crossings")
    @PreAuthorize("hasAuthority('geofence:read')")
    @Transactional(readOnly = true)
    public Page<Crossing> crossings(@RequestParam(required = false) UUID cursor) {
        return Page.of(jdbc.sql("""
                        SELECT c.id, c.geofence_id, g.name AS geofence_name, c.entity_id, c.transition, c.occurred_at
                        FROM crossing c JOIN geofence g ON g.id = c.geofence_id
                        WHERE c.entity_id = ANY(:visible) AND (CAST(:cursor AS uuid) IS NULL
                           OR (c.occurred_at, c.id) < (SELECT occurred_at, id FROM crossing WHERE id = :cursor))
                        ORDER BY c.occurred_at DESC, c.id DESC LIMIT :limit
                        """)
                .param("visible", access.visible().toArray(UUID[]::new)).param("cursor", cursor).param("limit", Page.SIZE + 1)
                .query(Crossing.class).list(), Crossing::id);
    }
}
