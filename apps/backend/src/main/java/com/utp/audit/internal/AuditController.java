package com.utp.audit.internal;

import java.time.Instant;
import java.util.UUID;

import com.utp.audit.Page;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
class AuditController {

    record AuditEventView(UUID id, UUID actorId, String action, UUID entityId, Instant from, Instant to, String purpose,
            Instant occurredAt, String staffName) {
    }

    private final JdbcClient jdbc;

    AuditController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/api/v1/audit-events")
    @PreAuthorize("hasAuthority('audit:read')")
    @Transactional(readOnly = true)
    public Page<AuditEventView> events(@RequestParam(required = false) UUID cursor) {
        var rows = jdbc.sql("""
                        SELECT id, actor_id, action, entity_id, lower(period) AS "from", upper(period) AS "to", purpose, occurred_at, staff_name
                        FROM audit_event
                        WHERE CAST(:cursor AS uuid) IS NULL
                           OR (occurred_at, id) < (SELECT occurred_at, id FROM audit_event WHERE id = :cursor)
                        ORDER BY occurred_at DESC, id DESC LIMIT :limit
                        """)
                .param("cursor", cursor).param("limit", Page.SIZE + 1)
                .query(AuditEventView.class).list();
        return Page.of(rows, AuditEventView::id);
    }
}
