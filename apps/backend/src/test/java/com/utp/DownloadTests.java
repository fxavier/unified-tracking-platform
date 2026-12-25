package com.utp;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import com.utp.organization.Tenant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.client.RestTestClient;
import org.springframework.transaction.support.TransactionTemplate;

/** A link opens a file only while the person it was made for may have it. */
class DownloadTests extends HttpTest {

    @Test
    void aLinkStopsWorkingWhenItsMakerIsRemoved() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        var manager = member(admin, "MANAGER", true);
        var link = export(manager, truck);
        var other = export(admin, truck);
        assertOpens(link);

        send(admin, HttpMethod.DELETE, "/members/" + manager.userId(), null).expectStatus().isNoContent();
        assertOpensNothing(link);
        assertOpens(other);
    }

    @Test
    void aLinkWorksOnlyWhileItsMakersRoleMayExport() {
        var admin = newOrganization();
        var manager = member(admin, "MANAGER", true);
        var link = export(manager, trackedVehicle(admin));

        for (var role : List.of("OPERATOR", "VIEWER")) {
            change(admin, manager, Map.of("role", role));
            assertOpensNothing(link);
        }
        // Given back before the link expires.
        change(admin, manager, Map.of("role", "MANAGER"));
        assertOpens(link);
        change(admin, manager, Map.of("role", "ADMIN"));
        assertOpens(link);
    }

    @Test
    void aLinkWorksOnlyWhileItsMakerSeesTheEntity() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        var another = trackedVehicle(admin);
        var manager = member(admin, "MANAGER", true);
        var link = export(manager, truck);

        change(admin, manager, Map.of("allEntities", false));
        assertOpensNothing(link);
        allow(admin, manager, another, null);
        assertOpensNothing(link);
        allow(admin, manager, truck, clock.instant().plus(Duration.ofMinutes(5)));
        assertOpens(link);
        clock.advance(Duration.ofMinutes(6));
        assertOpensNothing(link);
    }

    @Test
    void aLinkDoesNotWorkDuringASuspension() {
        var admin = newOrganization();
        var link = export(admin, trackedVehicle(admin));
        suspend(admin);
        assertOpensNothing(link);
        reactivate(admin);
        assertOpens(link);
    }

    @Test
    void eachAdministratorHasTheirOwnLinkToAPrivacyExport() {
        var admin = newOrganization();
        var leaving = member(admin, "ADMIN", true);
        var demoted = member(admin, "ADMIN", true);
        var manager = member(admin, "MANAGER", true);
        track(admin, vehicle(admin, "MZ-1"));
        suspend(admin);
        privacyExport(admin, "MZ-1").expectStatus().isNoContent();

        assertThat(emailedLinks(manager)).isEmpty();
        var links = Stream.of(admin, leaving, demoted).flatMap(member -> emailedLinks(member).stream()).toList();
        assertThat(links).hasSize(3).doesNotHaveDuplicates().allSatisfy(this::assertOpens);

        // During a suspension nobody can change the members.
        reactivate(admin);
        assertThat(links).allSatisfy(this::assertOpens);
        assertThat(recordedExports(admin)).hasSize(1);
        send(admin, HttpMethod.DELETE, "/members/" + leaving.userId(), null).expectStatus().isNoContent();
        change(admin, demoted, Map.of("role", "MANAGER", "allEntities", true));
        assertOpensNothing(links.get(1));
        assertOpensNothing(links.get(2));

        suspend(admin);
        clock.advance(Duration.ofHours(23));
        assertOpens(links.get(0));
        clock.advance(Duration.ofHours(1));
        assertOpensNothing(links.get(0));
    }

    @Test
    void aPrivacyExportThatCannotReachEveryAdministratorIsNotKept() {
        var admin = newOrganization();
        var unreachable = member(admin, "ADMIN", true);
        track(admin, vehicle(admin, "MZ-2"));
        suspend(admin);
        mailbox.refused.add(identities.people.get(unreachable.userId()).email());
        privacyExport(admin, "MZ-2").expectStatus().is5xxServerError();

        // Whoever was sent one before the failure gets another when staff try again.
        assertThat(emailedLinks(admin)).allSatisfy(this::assertOpensNothing);
        mailbox.refused.clear();
        privacyExport(admin, "MZ-2").expectStatus().isNoContent();
        assertOpens(emailedLinks(admin).getLast());
        reactivate(admin);
        assertThat(recordedExports(admin)).hasSize(1);
    }

    @Test
    void theAnswerIsTheSameWhetherTheExportExistsOrNot() {
        var admin = newOrganization();
        var link = export(admin, trackedVehicle(admin));
        var never = refusal(link + "x");
        assertThat(never).contains("Esta ligação não funciona", "lang=\"pt\"", "width=device-width");
        assertThat(refusal(link.replace(admin.organizationId().toString(), newOrganization().organizationId().toString()))).isEqualTo(never);
        for (var odd : List.of("abc/x", admin.organizationId() + "/%C3%A9%20%3Cx%3E", "abc/%C3%A9%20%3Cx%3E")) {
            assertThat(refusal("/api/v1/downloads/" + odd)).isEqualTo(never);
        }
        suspend(admin);
        assertThat(refusal(link)).isEqualTo(never);
        reactivate(admin);
        clock.advance(Duration.ofMinutes(16));
        assertThat(refusal(link)).isEqualTo(never);
    }

    /** As the version before this rule stores it, also while it is being replaced. */
    @Test
    void aFileWithoutAKnownMakerOpensForNobody(@Autowired JdbcClient jdbc, @Autowired TransactionTemplate transaction) {
        var admin = newOrganization();
        var link = export(admin, trackedVehicle(admin));
        Tenant.runAs(admin.organizationId(), () -> transaction.executeWithoutResult(status -> assertThat(jdbc.sql("""
                WITH old AS (DELETE FROM export_file RETURNING *)
                INSERT INTO export_file (id, organization_id, entity_id, period, name, content, link_hash, created_at, link_expires_at)
                SELECT gen_random_uuid(), organization_id, entity_id, period, name, content, link_hash, created_at, link_expires_at FROM old
                """).update()).isEqualTo(1)));
        assertOpensNothing(link);
    }

    private String export(Session session, Tracked truck) {
        return "/api/v1" + HttpTest.<String>read(post(session, "/exports", Map.of("entityId", truck.entityId(), "kind", "TRIPS",
                "purpose", "OPERATIONS", "from", clock.instant().minusSeconds(3600).toString(), "to", clock.instant().toString()))
                .expectStatus().isCreated(), "$.path");
    }

    /** Made by UTP's staff, who name the entity by its plate. */
    private RestTestClient.ResponseSpec privacyExport(Session session, String plate) {
        return platform(HttpMethod.POST, session, "/exports", Map.of("entity", plate, "kind", "TRIPS",
                "from", clock.instant().minusSeconds(3600).toString(), "to", clock.instant().toString()));
    }

    private void suspend(Session session) {
        platform(HttpMethod.POST, session, "/suspension", null).expectStatus().isNoContent();
    }

    private void reactivate(Session session) {
        platform(HttpMethod.DELETE, session, "/suspension", null).expectStatus().isNoContent();
    }

    private RestTestClient.ResponseSpec platform(HttpMethod method, Session session, String path, Object body) {
        return asPlatformAdministrator(method, "/platform/organizations/" + session.organizationId() + path, body);
    }

    private void change(Session admin, Session member, Map<String, Object> changes) {
        patch(admin, "/members/" + member.userId(), changes).expectStatus().isNoContent();
    }

    private void allow(Session admin, Session member, Tracked tracked, Instant until) {
        var access = new HashMap<String, Object>(Map.of("entityId", tracked.entityId()));
        access.put("expiresAt", until);
        send(admin, HttpMethod.PUT, "/members/" + member.userId() + "/entity-access", List.of(access)).expectStatus().isNoContent();
    }

    private List<?> recordedExports(Session admin) {
        return read(get(admin, "/audit-events").expectStatus().isOk(), "$.items[?(@.action == 'TRIPS_EXPORTED')]");
    }

    private List<String> emailedLinks(Session member) {
        return mailbox.to(identities.people.get(member.userId()).email()).stream()
                .map(message -> message.getText().replaceAll("(?s).*http://localhost:8080(\\S+).*", "$1")).toList();
    }

    /** As a browser does: without signing in. */
    private RestTestClient.ResponseSpec open(String link) {
        return http.get().uri(URI.create(link)).header("Accept", "text/html,*/*;q=0.8").exchange();
    }

    private void assertOpens(String link) {
        open(link).expectStatus().isOk().expectBody(String.class).value(csv -> assertThat(csv).contains("Início;Fim"));
    }

    private void assertOpensNothing(String link) {
        open(link).expectStatus().isNotFound();
    }

    private String refusal(String link) {
        return open(link).expectStatus().isNotFound().expectHeader().contentType("text/html;charset=UTF-8")
                .expectHeader().doesNotExist("Content-Disposition").expectBody(String.class).returnResult().getResponseBody();
    }
}
