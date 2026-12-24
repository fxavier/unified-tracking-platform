package com.utp.alerts.internal;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.UUID;

import com.utp.audit.Page;
import com.utp.fleet.EntityAccess;
import com.utp.organization.CurrentMember;
import com.utp.organization.NotFoundException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/alerts")
class AlertController {

    /** @param endedAt when the condition ended; always null for a crossing, which has no end */
    record Alert(UUID id, UUID entityId, String type, UUID geofenceId, Instant occurredAt, Instant endedAt,
            String acknowledgedByName, Instant acknowledgedAt) {
    }

    private final JdbcClient jdbc;
    private final EntityAccess access;
    private final Clock clock;

    AlertController(JdbcClient jdbc, EntityAccess access, Clock clock) {
        this.jdbc = jdbc;
        this.access = access;
        this.clock = clock;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('alerts:read')")
    @Transactional(readOnly = true)
    public Page<Alert> all(@RequestParam(required = false) UUID cursor) {
        return Page.of(jdbc.sql("""
                        SELECT id, entity_id, type, geofence_id, occurred_at, ended_at, acknowledged_by_name, acknowledged_at
                        FROM alert
                        WHERE entity_id = ANY(:visible) AND (CAST(:cursor AS uuid) IS NULL
                           OR (occurred_at, id) < (SELECT occurred_at, id FROM alert WHERE id = :cursor))
                        ORDER BY occurred_at DESC, id DESC LIMIT :limit
                        """)
                .param("visible", access.visible().toArray(UUID[]::new)).param("cursor", cursor).param("limit", Page.SIZE + 1)
                .query(Alert.class).list(), Alert::id);
    }

    /** The first person to acknowledge an alert stays on it. */
    @PostMapping("/{id}/acknowledge")
    @PreAuthorize("hasAuthority('alerts:manage')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Transactional
    public void acknowledge(@PathVariable UUID id, @AuthenticationPrincipal Jwt jwt) {
        var visible = access.visible();
        if (jdbc.sql("SELECT entity_id FROM alert WHERE id = ?").param(id).query(UUID.class).optional()
                .filter(visible::contains).isEmpty()) {
            throw new NotFoundException(id);
        }
        jdbc.sql("""
                        UPDATE alert SET acknowledged_by = ?, acknowledged_by_name = left(?, 200), acknowledged_at = ?
                        WHERE id = ? AND acknowledged_at IS NULL
                        """)
                .params(CurrentMember.get().userId(), jwt.getClaimAsString("name"), Timestamp.from(clock.instant()), id).update();
    }
}
