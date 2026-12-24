package com.utp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.utp.organization.Tenant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

class RetentionTests extends HttpTest {

    @Autowired
    JdbcClient app;
    @Autowired
    TransactionTemplate transaction;

    final JdbcClient owner = JdbcClient.create(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    @Test
    void whatIsOlderThanTheOrganizationsPeriodGoes() {
        var shorter = newOrganization();
        var longer = newOrganization();
        patch(shorter, "/organization", Map.of("retentionDays", 30)).expectStatus().isOk();
        var trucks = List.of(trackedVehicle(shorter), trackedVehicle(longer));
        var sessions = List.of(shorter, longer);
        var start = now();
        for (int i = 0; i < 2; i++) {
            var fence = geofenceBody("Armazém", trucks.get(i));
            fence.put("alertOnExit", true);
            post(sessions.get(i), "/geofences", fence).expectStatus().isCreated();
            report(trucks.get(i), start.minusSeconds(180), -25.9, 32.6);
            report(trucks.get(i), start.minusSeconds(120), -25.95, 32.6);
            report(trucks.get(i), start.minusSeconds(60), -25.95, 32.6);
            assertThat(alerts(sessions.get(i))).hasSize(1);
        }

        clock.advance(Duration.ofDays(29));
        delete();
        assertThat(positions(shorter, trucks.get(0), start)).hasSize(3);

        clock.advance(Duration.ofDays(2));
        delete();
        assertThat(positions(shorter, trucks.get(0), start)).isEmpty();
        assertThat(latest(shorter)).isEmpty();
        assertThat(crossings(shorter)).isEmpty();
        assertThat(alerts(shorter)).isEmpty();
        assertThat(positions(longer, trucks.get(1), start)).hasSize(3);
        assertThat(latest(longer)).hasSize(1);
        assertThat(crossings(longer)).hasSize(1);
        assertThat(alerts(longer)).hasSize(1);
        assertThat(lastRun(shorter)).contains("\"position\": 3", "\"alert\": 1", "\"crossing\": 1", "\"latest_position\": 1");
        assertThat(lastRun(longer)).contains("\"position\": 0");

        // A shorter period counts from the next night, even while the organization is suspended.
        patch(longer, "/organization", Map.of("retentionDays", 30)).expectStatus().isOk();
        asPlatformAdministrator(HttpMethod.POST, "/platform/organizations/" + longer.organizationId() + "/suspension", null)
                .expectStatus().isNoContent();
        clock.advance(Duration.ofDays(1));
        delete();
        assertThat(lastRun(longer)).contains("\"position\": 3");
    }

    @Test
    void newerDataAndTheConditionsThatStillLastStay() {
        var admin = newOrganization();
        patch(admin, "/organization", Map.of("retentionDays", 30)).expectStatus().isOk();
        var truck = trackedVehicle(admin);
        var start = now();
        battery(truck, start, 5);
        clock.advance(Duration.ofDays(31));
        battery(truck, now(), 5);
        delete();
        assertThat(positions(admin, truck, start)).isEmpty();
        assertThat(latest(admin)).hasSize(1);
        assertThat(alerts(admin)).hasSize(1);

        battery(truck, now().plusSeconds(1), 90);
        clock.advance(Duration.ofDays(1));
        delete();
        assertThat(alerts(admin)).isEmpty();
    }

    @Test
    void moreThanOneBatchIsDeleted() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        var other = trackedVehicle(admin);
        for (var tracked : List.of(truck, other)) {
            owner.sql("""
                            INSERT INTO position (organization_id, entity_id, source_id, event_id, recorded_at, received_at, location)
                            SELECT ?, ?, ?, 'x', now() - interval '91 days' - n * interval '1 second', now(), 'POINT(32.6 -25.9)'
                            FROM generate_series(1, 6000) n
                            """)
                    .params(admin.organizationId(), UUID.fromString(tracked.entityId()), UUID.fromString(tracked.sourceId())).update();
        }
        clock.advance(Duration.ofDays(1));
        delete();
        assertThat(lastRun(admin)).contains("\"position\": 12000");
        assertThat(owner.sql("SELECT count(*) FROM position WHERE organization_id = ?").param(admin.organizationId())
                .query(Integer.class).single()).isZero();
    }

    @Test
    void quarantinedPositionsGoAfterTwoWeeks() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        report(truck.imei(), now(), 0, 0, Map.of("valid", false)).expectStatus().isNoContent();
        clock.advance(Duration.ofDays(13));
        delete();
        assertThat(HttpTest.<List<?>>read(get(admin, "/tracking/quarantine"), "$")).hasSize(1);
        clock.advance(Duration.ofDays(2));
        delete();
        assertThat(HttpTest.<List<?>>read(get(admin, "/tracking/quarantine"), "$")).isEmpty();
    }

    @Test
    void auditRecordsGoAfterTwoYearsAndTheApplicationCannotDeleteOthers() {
        var admin = newOrganization();
        var other = newOrganization();
        for (var session : List.of(admin, other)) {
            owner.sql("INSERT INTO audit_event (id, organization_id, action, occurred_at) VALUES (?, ?, 'OLD', now() - interval '731 days')")
                    .params(UUID.randomUUID(), session.organizationId()).update();
            owner.sql("INSERT INTO audit_event (id, organization_id, action, occurred_at) VALUES (?, ?, 'RECENT', now() - interval '729 days')")
                    .params(UUID.randomUUID(), session.organizationId()).update();
        }
        // Asked for by one organization, it touches no other.
        Integer deleted = Tenant.callAs(admin.organizationId(), () -> transaction.execute(status ->
                app.sql("SELECT delete_expired_audit_events(100)").query(Integer.class).single()));
        assertThat(deleted).isEqualTo(1);
        assertThat(actions(admin)).containsExactly("INVITATION_ACCEPTED", "ORGANIZATION_CREATED", "RECENT");
        assertThat(actions(other)).containsExactly("INVITATION_ACCEPTED", "ORGANIZATION_CREATED", "RECENT", "OLD");
        clock.advance(Duration.ofDays(1));
        delete();
        assertThat(actions(other)).containsExactly("INVITATION_ACCEPTED", "ORGANIZATION_CREATED", "RECENT");
        assertThatThrownBy(() -> Tenant.callAs(admin.organizationId(), () -> transaction.execute(status ->
                app.sql("DELETE FROM audit_event").update()))).rootCause().hasMessageContaining("permission denied");
    }

    @Test
    void erasedDataStillCannotReturn() {
        var admin = newOrganization();
        patch(admin, "/organization", Map.of("retentionDays", 30)).expectStatus().isOk();
        var truck = trackedVehicle(admin);
        var start = now().minusSeconds(60);
        report(truck, start, -25.9, 32.6);
        post(admin, "/entities/" + truck.entityId() + "/erasure", Map.of()).expectStatus().isAccepted();
        clock.advance(Duration.ofDays(29));
        delete();
        report(truck, start, -25.9, 32.6);
        assertThat(positions(admin, truck, start)).isEmpty();
    }

    @Test
    void aMissedNightIsMadeUpForAndOneNightCountsOnce() {
        var admin = newOrganization();
        delete();
        clock.advance(Duration.ofDays(3));
        delete();
        delete();
        clock.advance(Duration.ofDays(1));
        delete();
        assertThat(owner.sql("SELECT count(*) FROM retention_run WHERE organization_id = ?").param(admin.organizationId())
                .query(Integer.class).single()).isEqualTo(2);
    }

    @Test
    void aFailureInOneOrganizationStopsNoOther() {
        var broken = newOrganization();
        var healthy = newOrganization();
        owner.sql("""
                CREATE FUNCTION refuse() RETURNS trigger LANGUAGE plpgsql AS $$ BEGIN
                    IF NEW.organization_id = '%s' THEN RAISE EXCEPTION 'on purpose'; END IF; RETURN NEW; END $$
                """.formatted(broken.organizationId())).update();
        owner.sql("CREATE TRIGGER refuse BEFORE INSERT ON retention_run FOR EACH ROW EXECUTE FUNCTION refuse()").update();
        try {
            clock.advance(Duration.ofDays(1));
            delete();
        } finally {
            owner.sql("DROP TRIGGER refuse ON retention_run").update();
            owner.sql("DROP FUNCTION refuse").update();
        }
        assertThat(lastRun(healthy)).isNotEmpty();
        assertThat(lastRun(broken)).isEmpty();
        delete();
        assertThat(lastRun(broken)).isNotEmpty();
    }

    private void delete() {
        runJob("RetentionJob.run");
    }

    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.SECONDS);
    }

    private void battery(Tracked truck, Instant at, int percentage) {
        report(truck.imei(), at, -25.9, 32.6, Map.of("attributes", Map.of("batteryLevel", percentage))).expectStatus().isNoContent();
    }

    private List<?> positions(Session session, Tracked truck, Instant around) {
        return read(history(session, truck.entityId(), around.minusSeconds(3600), around.plusSeconds(3600), "OPERATIONS"), "$");
    }

    private List<?> latest(Session session) {
        return read(get(session, "/tracking/latest"), "$.positions");
    }

    private List<String> actions(Session session) {
        return read(get(session, "/audit-events"), "$.items[*].action");
    }

    private String lastRun(Session session) {
        return owner.sql("SELECT deleted::text FROM retention_run WHERE organization_id = ? ORDER BY completed_at DESC LIMIT 1")
                .param(session.organizationId()).query(String.class).optional().orElse("");
    }
}
