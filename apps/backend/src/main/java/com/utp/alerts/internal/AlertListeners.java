package com.utp.alerts.internal;

import java.sql.Timestamp;
import java.util.UUID;

import com.utp.geofencing.CrossingRecorded;
import com.utp.geofencing.Crossings;
import com.utp.organization.Organizations;
import com.utp.organization.Tenant;
import com.utp.tracking.ConditionChanged;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * Raises alerts. Each listener runs after the positions are safely stored; if it fails, the event is handed over again
 * later, so a listener must accept the same event twice and events in the wrong order.
 */
@Component
class AlertListeners {

    private final Crossings crossings;
    private final Organizations organizations;
    private final JdbcClient jdbc;
    private final TransactionTemplate newTransaction;

    AlertListeners(Crossings crossings, Organizations organizations, JdbcClient jdbc, PlatformTransactionManager transactions) {
        this.crossings = crossings;
        this.organizations = organizations;
        this.jdbc = jdbc;
        this.newTransaction = new TransactionTemplate(transactions);
        this.newTransaction.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @TransactionalEventListener
    void on(CrossingRecorded event) {
        Tenant.runAs(event.organizationId(), () -> newTransaction.executeWithoutResult(status ->
                // Empty when the crossing has been erased since.
                crossings.find(event.crossingId()).filter(this::raisesAlert).ifPresent(this::raise)));
    }

    @TransactionalEventListener
    void on(ConditionChanged event) {
        Tenant.runAs(event.organizationId(), () -> newTransaction.executeWithoutResult(status ->
                // The end may be handled before a start that failed at first, so either can create the alert.
                jdbc.sql("""
                                INSERT INTO alert (id, organization_id, entity_id, type, occurred_at, ended_at)
                                VALUES (:id, :organization, :entity, :type, :start, :end)
                                ON CONFLICT (id) DO UPDATE SET ended_at = coalesce(alert.ended_at, EXCLUDED.ended_at)
                                """)
                        .param("id", event.conditionId()).param("organization", Tenant.id()).param("entity", event.entityId())
                        .param("type", event.type().name()).param("start", Timestamp.from(event.startedAt()))
                        .param("end", event.endedAt() == null ? null : Timestamp.from(event.endedAt()))
                        .update()));
    }

    private boolean raisesAlert(Crossings.Crossing crossing) {
        return crossing.alertWanted() && (crossing.activeHours() == null
                || crossing.activeHours().contain(crossing.occurredAt().atZone(organizations.timeZone()).toLocalDateTime()));
    }

    private void raise(Crossings.Crossing crossing) {
        jdbc.sql("""
                        INSERT INTO alert (id, organization_id, entity_id, type, crossing_id, geofence_id, occurred_at)
                        VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT (crossing_id) DO NOTHING
                        """)
                .params(UUID.randomUUID(), Tenant.id(), crossing.entityId(),
                        crossing.entered() ? "GEOFENCE_ENTERED" : "GEOFENCE_EXITED", crossing.id(), crossing.geofenceId(),
                        Timestamp.from(crossing.occurredAt()))
                .update();
    }
}
