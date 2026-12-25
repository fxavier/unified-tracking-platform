package com.utp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.utp.audit.Removals;
import com.utp.organization.Tenant;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.HttpMethod;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.scheduling.annotation.ScheduledAnnotationBeanPostProcessor;
import org.springframework.test.web.servlet.client.RestTestClient;

/**
 * Really dumps UTP's database, removes things, restores the dump and starts UTP on it. The fakes go back to the same
 * moment. infrastructure/production/test/run.sh does the same with the real Keycloak and Traccar.
 */
class RestoreTests extends HttpTest {

    private static int databases;

    @TempDir
    Path list;
    private String database;
    private ConfigurableApplicationContext utp;
    private Map<UUID, Set<UUID>> membershipsInKeycloak;
    private final Instant now = Instant.now().truncatedTo(ChronoUnit.SECONDS);

    @BeforeEach
    void startOnANewDatabase() {
        database = newDatabase();
        start();
    }

    @AfterEach
    void stop() {
        utp.close();
    }

    @Test
    void whoLostAccessDoesNotGetItBack() {
        var admin = newOrganization();
        var first = trackedVehicle(admin);
        var second = trackedVehicle(admin);
        var third = trackedVehicle(admin);
        var removed = member(admin, "VIEWER", true);
        var demoted = member(admin, "MANAGER", true);
        var limited = limited(admin, first, second);
        var returned = limited(admin, first, second);
        var invitedAgain = member(admin, "MANAGER", true);
        var successor = member(admin, "VIEWER", true);
        var untouched = limited(admin, first);
        var withdrawn = invite(admin);
        var refused = invite(admin);
        var accepted = invite(admin);
        var acceptedAndRemoved = invite(admin);
        post(admin, "/support-access", null).expectStatus().isNoContent();
        backUp();

        remove(admin, removed);
        change(admin, demoted, Map.of("role", "VIEWER", "allEntities", false));
        access(admin, demoted, first);
        access(admin, limited, second);
        // Leaves, and comes back with less than before.
        var email = email(returned);
        remove(admin, returned);
        invite(admin, email, false);
        access(admin, invitationOf(admin, email), third);
        join(email, admin.organizationId());
        remove(admin, invitedAgain);
        invite(admin, email(invitedAgain), true);
        send(admin, HttpMethod.DELETE, "/members/" + invitationOf(admin, withdrawn), null).expectStatus().isNoContent();
        asPerson(signIn(refused, admin.organizationId()), HttpMethod.DELETE, admin).expectStatus().isNoContent();
        change(admin, invitationOf(admin, accepted), Map.of("allEntities", false));
        join(accepted, admin.organizationId());
        remove(admin, join(acceptedAndRemoved, admin.organizationId()));
        send(admin, HttpMethod.DELETE, "/support-access", null).expectStatus().isNoContent();
        // The administrator hands over and leaves.
        change(admin, successor, Map.of("role", "ADMIN"));
        remove(successor, admin);
        IDENTITIES.withSecondFactor.remove(successor.userId());
        restore();

        for (var gone : List.of(removed, invitedAgain, admin)) {
            get(gone, "/entities").expectStatus().isForbidden();
            assertThat(IDENTITIES.memberships.get(gone.userId())).as("in Keycloak").doesNotContain(admin.organizationId());
        }
        assertThat(entities(demoted)).containsExactly(first.entityId());
        history(demoted, first.entityId(), now.minusSeconds(60), now, "OPERATIONS").expectStatus().isForbidden();
        assertThat(entities(limited)).containsExactly(second.entityId());
        assertThat(entities(returned)).containsExactly(third.entityId());
        assertThat(entities(untouched)).containsExactly(first.entityId());
        assertThat(entities(successor)).hasSize(3);
        assertThat(IDENTITIES.withSecondFactor).contains(successor.userId());
        get(successor, "/audit-events").expectStatus().isOk();
        assertThat(HttpTest.<Object>read(get(successor, "/support-access"), "$.until")).isNull();
        // Whoever accepted after the restored moment is asked again, for no more than they had.
        List<String> invited = read(get(successor, "/members"), "$[?(@.invitedUntil != null)].email");
        assertThat(invited).containsExactly(accepted);
        assertThat(entities(join(accepted, admin.organizationId()))).isEmpty();
        for (var nobody : List.of(withdrawn, refused, acceptedAndRemoved)) {
            asPerson(signIn(nobody, admin.organizationId()), HttpMethod.POST, admin).expectStatus().isNotFound();
        }
        List<String> actions = read(get(successor, "/audit-events"), "$.items[*].action");
        assertThat(actions).contains("REAPPLIED_MEMBER", "REAPPLIED_SUPPORT");
    }

    @Test
    void theLastStateOfASuspensionCounts() {
        var suspended = newOrganization();
        var back = newOrganization();
        suspension(back, HttpMethod.POST);
        patch(suspended, "/organization", Map.of("retentionDays", 200)).expectStatus().isOk();
        backUp();

        patch(suspended, "/organization", Map.of("retentionDays", 40)).expectStatus().isOk();
        suspension(suspended, HttpMethod.POST);
        suspension(suspended, HttpMethod.DELETE);
        suspension(suspended, HttpMethod.POST);
        suspension(back, HttpMethod.DELETE);
        // The restored database does not know this one at all.
        var later = newOrganization();
        remove(later, member(later, "VIEWER", true));
        restore();

        get(suspended, "/entities").expectStatus().isForbidden();
        get(back, "/entities").expectStatus().isOk();
        suspension(suspended, HttpMethod.DELETE);
        assertThat(HttpTest.<Integer>read(get(suspended, "/organization"), "$.retentionDays")).isEqualTo(40);
        assertThat(database().sql("SELECT past_suspensions::text FROM organization WHERE id = ?").param(suspended.organizationId())
                .query(String.class).single().split("\\),")).as("both suspensions").hasSize(2);
        get(later, "/entities").expectStatus().isForbidden();
    }

    @Test
    void aSettingSavedDuringASuspensionDoesNotReopenTheOrganization() throws Exception {
        var admin = newOrganization();
        var days = HttpTest.<Integer>read(get(admin, "/organization"), "$.retentionDays");
        backUp();
        try (var threads = Executors.newFixedThreadPool(2); var connection = DriverManager.getConnection(url(), POSTGRES.getUsername(), POSTGRES.getPassword());
                var statement = connection.createStatement()) {
            connection.setAutoCommit(false);
            // Both record what they did in the audit log last, so the suspension waits just before it is stored.
            statement.execute("LOCK TABLE audit_event IN SHARE MODE");
            var suspending = threads.submit(() -> suspension(admin, HttpMethod.POST));
            assertThatThrownBy(() -> suspending.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
            var saving = threads.submit(() -> patch(admin, "/organization", Map.of("retentionDays", days)).expectStatus().isOk());
            assertThatThrownBy(() -> saving.get(1, TimeUnit.SECONDS)).isInstanceOf(TimeoutException.class);
            connection.commit();
            suspending.get(10, TimeUnit.SECONDS);
            saving.get(10, TimeUnit.SECONDS);
        }
        get(admin, "/entities").expectStatus().isForbidden();
        restore();

        get(admin, "/entities").expectStatus().isForbidden();
    }

    @Test
    void anEntryThatArrivesLateDoesNotUndoANewerChange() {
        var admin = newOrganization();
        suspension(admin, HttpMethod.POST);
        suspension(admin, HttpMethod.DELETE);
        assertThat(database().sql("DELETE FROM removal WHERE kind = 'ORGANIZATION' AND organization_id = ? AND state ->> 'suspendedAt' IS NOT NULL")
                .param(admin.organizationId()).update()).isEqualTo(1);
        utp.close();
        start();

        get(admin, "/entities").expectStatus().isOk();
    }

    @Test
    void erasedAndExpiredDataStaysAwayAndTheRestIsRecoveredFromTraccar() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        var other = trackedVehicle(admin);
        var old = now.minus(Duration.ofDays(29));
        for (var at : List.of(now.minusSeconds(7200), now.minusSeconds(3600))) {
            report(truck, at, -25.9, 32.6);
            TRACCAR.received(truck.imei(), at, Instant.now(), -25.9, 32.6);
        }
        report(truck.imei(), now.minusSeconds(7100), -25.9, 32.6, Map.of("valid", false));
        report(other, old, -25.9, 32.6);
        assertThat(positions(admin, truck, now)).hasSize(2);
        backUp();

        // Traccar has these, but the restored UTP has not.
        TRACCAR.received(truck.imei(), now.minusSeconds(7000), Instant.now(), -25.9, 32.6);
        TRACCAR.received(truck.imei(), now.minusSeconds(3500), Instant.now(), -25.9, 32.6);
        String erasure = read(post(admin, "/entities/" + truck.entityId() + "/erasure",
                Map.of("from", now.minusSeconds(8000).toString(), "to", now.minusSeconds(5000).toString())).expectStatus().isAccepted(), "$.id");
        runJob("TraccarErasure.erase");
        // Deleted by the shorter period, which does not come back by choosing a longer one afterwards.
        patch(admin, "/organization", Map.of("retentionDays", 30)).expectStatus().isOk();
        clock.advance(Duration.ofDays(2));
        runJob("RetentionJob.run");
        assertThat(positions(admin, other, old)).isEmpty();
        patch(admin, "/organization", Map.of("retentionDays", 90)).expectStatus().isOk();
        restore();
        // Traccar went back as well.
        TRACCAR.received(truck.imei(), now.minusSeconds(7200), Instant.now(), -25.9, 32.6);
        TRACCAR.received(truck.imei(), now.minusSeconds(7000), Instant.now(), -25.9, 32.6);

        assertThat(positions(admin, truck, now)).containsExactly(now.minusSeconds(3600));
        assertThat(positions(admin, other, old)).isEmpty();
        assertThat(HttpTest.<List<?>>read(get(admin, "/tracking/quarantine"), "$")).isEmpty();
        runJob("TraccarSync.reconcile");
        assertThat(positions(admin, truck, now)).containsExactly(now.minusSeconds(3600), now.minusSeconds(3500));
        runJob("TraccarErasure.erase");
        assertThat(TRACCAR.positionsOf(truck.imei())).allMatch(at -> at.isAfter(now.minusSeconds(5000)));
        assertThat(HttpTest.<List<String>>read(get(admin, "/erasures"), "$[?(@.completedAt != null)].id")).containsExactly(erasure);
        assertThat(HttpTest.<List<String>>read(get(admin, "/audit-events"), "$.items[?(@.action == 'DATA_ERASED')].from"))
                .containsExactly(now.minusSeconds(8000).toString());
    }

    @Test
    void whatWasTakenOutOfTheFleetStaysOut() {
        var admin = newOrganization();
        var archived = trackedVehicle(admin);
        var deleted = trackedVehicle(admin);
        var revoked = trackedVehicle(admin);
        var unassigned = trackedVehicle(admin);
        var fence = geofence(admin, "Casa", unassigned);
        for (var truck : List.of(archived, deleted, revoked, unassigned)) {
            report(truck, now.minusSeconds(600), -25.9, 32.6);
        }
        backUp();

        post(admin, "/entities/" + archived.entityId() + "/archive", null).expectStatus().isOk();
        post(admin, "/entities/" + deleted.entityId() + "/erasure", Map.of()).expectStatus().isAccepted();
        send(admin, HttpMethod.DELETE, "/entities/" + deleted.entityId(), null).expectStatus().isNoContent();
        post(admin, "/sources/" + revoked.sourceId() + "/revoke", null).expectStatus().isNoContent();
        // It belongs to somebody else now.
        var stranger = newOrganization();
        post(stranger, "/sources", Map.of("externalId", revoked.imei())).expectStatus().isCreated();
        List<String> assignment = read(get(admin, "/sources/" + unassigned.sourceId() + "/assignments"), "$[*].id");
        post(admin, "/sources/" + unassigned.sourceId() + "/assignments/" + assignment.getFirst() + "/end", Map.of()).expectStatus().isNoContent();
        send(admin, HttpMethod.DELETE, "/geofences/" + fence, null).expectStatus().isNoContent();
        restore();

        assertThat(HttpTest.<List<String>>read(get(admin, "/entities"), "$[?(@.status == 'ACTIVE')].id"))
                .containsExactlyInAnyOrder(revoked.entityId(), unassigned.entityId());
        assertThat(HttpTest.<List<String>>read(get(admin, "/entities"), "$[*].id")).doesNotContain(deleted.entityId()).hasSize(3);
        assertThat(HttpTest.<List<?>>read(get(admin, "/geofences"), "$")).isEmpty();
        var later = Instant.now().truncatedTo(ChronoUnit.SECONDS).plusSeconds(1);
        for (var truck : List.of(archived, revoked, unassigned)) {
            report(truck, later, -25.8, 32.6);
            assertThat(positions(admin, truck, now)).containsExactly(now.minusSeconds(600));
        }
        // Its new owner registers it again.
        var newOwner = newOrganization();
        post(newOwner, "/sources", Map.of("externalId", revoked.imei())).expectStatus().isCreated();
    }

    @Test
    void utpStaysClosedUntilEverythingIsDoneAndDoesItOnce() {
        var admin = newOrganization();
        var viewer = member(admin, "VIEWER", true);
        var truck = trackedVehicle(admin);
        report(truck, now.minusSeconds(60), -25.9, 32.6);
        backUp();
        remove(admin, viewer);
        post(admin, "/entities/" + truck.entityId() + "/erasure", Map.of()).expectStatus().isAccepted();

        IDENTITIES.down = true;
        assertThatThrownBy(this::restore).hasStackTraceContaining("Keycloak is down");
        assertThatThrownBy(this::start).as("after a restart").hasStackTraceContaining("Keycloak is down");
        IDENTITIES.down = false;
        var signedOut = IDENTITIES.sessionsEnded;
        start();
        assertThat(IDENTITIES.sessionsEnded).as("everybody has to sign in again").isEqualTo(signedOut + 1);
        get(viewer, "/entities").expectStatus().isForbidden();
        assertThat(positions(admin, truck, now)).isEmpty();

        var actions = actions(admin);
        assertThat(actions).containsOnlyOnce("REAPPLIED_MEMBER").containsOnlyOnce("DATA_ERASED");
        // What was done since is not undone by an ordinary restart.
        var again = member(admin, "VIEWER", true);
        utp.close();
        start();
        get(again, "/entities").expectStatus().isOk();
        assertThat(IDENTITIES.sessionsEnded).isEqualTo(signedOut + 1);
        assertThat(actions(admin)).filteredOn(action -> action.startsWith("REAPPLIED")).containsExactlyInAnyOrder("REAPPLIED_MEMBER", "REAPPLIED_ERASURE");

        // Also when the same backup is restored once more.
        restore();
        get(viewer, "/entities").expectStatus().isForbidden();
        assertThat(positions(admin, truck, now)).isEmpty();
    }

    @Test
    void whatUtpDidNotManageToWriteIsWrittenLater() throws IOException {
        var admin = newOrganization();
        var viewer = member(admin, "VIEWER", true);
        var kept = member(admin, "VIEWER", true);
        backUp();
        remove(admin, viewer);
        // As if UTP had stopped just before.
        for (var file : files()) {
            if (Files.readString(file).contains(viewer.userId().toString())) {
                Files.delete(file);
                // And something else were just writing it.
                Files.createDirectory(Path.of(file + ".tmp"));
            }
        }
        utp.close();
        start();
        runJob("RestoredDatabase.completeList");
        // A change that was refused is not one: the last administrator cannot leave.
        var before = files().size();
        send(admin, HttpMethod.DELETE, "/members/" + admin.userId(), null).expectStatus().isEqualTo(409);
        assertThat(files()).hasSize(before);
        restore();

        get(viewer, "/entities").expectStatus().isForbidden();
        get(kept, "/entities").expectStatus().isOk();
        get(admin, "/members").expectStatus().isOk();
    }

    @Test
    void whatCannotBeWrittenLeavesNothingBehind() throws IOException {
        var admin = newOrganization();
        // Something is in the way, so that writing fails at the very end.
        var file = files().getFirst();
        Files.delete(file);
        Files.createDirectory(file);

        assertThatThrownBy(() -> Tenant.runAs(admin.organizationId(), () -> utp.getBean(Removals.class).complete(List.of())))
                .isInstanceOf(UncheckedIOException.class);
        assertThat(files()).noneMatch(left -> left.toString().endsWith(".tmp"));
    }

    @Test
    void withoutItsListUtpDoesNotOpenUnlessSomeoneAcceptsIt() throws IOException {
        var admin = newOrganization();
        remove(admin, member(admin, "VIEWER", true));
        database().sql("UPDATE removal SET recorded_at = recorded_at - interval '2 hours'").update();
        backUp();
        for (var file : files()) {
            Files.delete(file);
        }
        // The copying goes on, but that is not a list.
        Files.createFile(list.resolve("copied"));
        assertThatThrownBy(this::restore).hasStackTraceContaining("The list of removals is empty");

        Files.createFile(list.resolve("accepted"));
        start();
        get(admin, "/members").expectStatus().isOk();
        runJob("RestoredDatabase.completeList");
        assertThat(files()).isNotEmpty();
    }

    @Test
    void theListSaysNothingPersonalAndForgetsAfterThreeWeeks() throws IOException {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        report(truck, now.minusSeconds(60), -25.912345, 32.654321);
        var viewer = member(admin, "VIEWER", false);
        access(admin, viewer, truck);
        var email = email(viewer);
        remove(admin, viewer);
        post(admin, "/entities/" + truck.entityId() + "/erasure", Map.of()).expectStatus().isAccepted();
        backUp();
        var written = new StringBuilder();
        for (var file : files()) {
            written.append(Files.readString(file));
        }
        assertThat(written.toString()).contains(truck.entityId(), viewer.userId().toString())
                .doesNotContain("@", email, "25.9", "32.6", "Macuácua", "Test", "Vehicle", "Organization ");

        clock.advance(Duration.ofDays(20));
        runJob("RetentionJob.run");
        runJob("RestoredDatabase.completeList");
        assertThat(written(viewer)).isTrue();
        clock.advance(Duration.ofDays(2));
        runJob("RetentionJob.run");
        assertThat(written(viewer)).as("together with its row, or it would look like a restore").isFalse();
        runJob("RestoredDatabase.completeList");
        assertThat(written(viewer)).isFalse();
        assertThat(database().sql("SELECT count(*) FROM removal WHERE subject = ?").param(viewer.userId()).query(Integer.class).single()).isZero();
    }

    private void start() {
        utp = new SpringApplicationBuilder(UtpApplication.class, Outside.class).initializers(context -> LogWatch.attach()).run(
                "--server.address=127.0.0.1", "--server.port=0", "--spring.datasource.url=" + url(), "--spring.datasource.password=utp_app",
                "--spring.flyway.password=" + POSTGRES.getPassword(), "--utp.public-url=http://localhost:8080/",
                "--UTP_TRACCAR_URL=" + TRACCAR.url(), "--UTP_TRACCAR_TOKEN=" + FakeTraccar.TOKEN, "--utp.traccar.secret=" + TRACCAR_SECRET,
                "--utp.jobs.initial-delay=P1D", "--utp.keycloak.client-secret=utp-backend", "--UTP_REMOVALS_DIR=" + list);
        http = RestTestClient.bindToServer().baseUrl("http://127.0.0.1:" + utp.getEnvironment().getProperty("local.server.port")).build();
        scheduler = utp.getBean(ScheduledAnnotationBeanPostProcessor.class);
    }

    private void backUp() {
        run("pg_dump", "-Fc", "-U", POSTGRES.getUsername(), "-f", "/tmp/backup", database);
        membershipsInKeycloak = copy(IDENTITIES.memberships);
    }

    /** Loses the present database and starts UTP on the backup. */
    private void restore() {
        utp.close();
        database = newDatabase();
        run("pg_restore", "--exit-on-error", "-U", POSTGRES.getUsername(), "-d", database, "/tmp/backup");
        IDENTITIES.memberships.putAll(copy(membershipsInKeycloak));
        start();
    }

    private static Map<UUID, Set<UUID>> copy(Map<UUID, Set<UUID>> memberships) {
        return memberships.entrySet().stream().collect(Collectors.toMap(Map.Entry::getKey, entry -> new HashSet<>(entry.getValue()), (a, b) -> b, HashMap::new));
    }

    private static String newDatabase() {
        var name = "restore_" + ++databases;
        run("createdb", "-U", POSTGRES.getUsername(), name);
        return name;
    }

    private static void run(String... command) {
        try {
            var result = POSTGRES.execInContainer(command);
            assertThat(result.getExitCode()).as(result.getStderr()).isZero();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    private String url() {
        return "jdbc:postgresql://" + POSTGRES.getHost() + ":" + POSTGRES.getMappedPort(5432) + "/" + database;
    }

    private JdbcClient database() {
        return JdbcClient.create(new DriverManagerDataSource(url(), POSTGRES.getUsername(), POSTGRES.getPassword()));
    }

    private List<Path> files() {
        try (Stream<Path> files = Files.list(list)) {
            return files.toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private boolean written(Session person) throws IOException {
        for (var file : files()) {
            if (Files.readString(file).contains(person.userId().toString())) {
                return true;
            }
        }
        return false;
    }

    private Session limited(Session admin, Tracked... entities) {
        var member = member(admin, "VIEWER", false);
        access(admin, member, entities);
        return member;
    }

    private void access(Session admin, Session member, Tracked... entities) {
        access(admin, member.userId().toString(), entities);
    }

    private void access(Session admin, String userId, Tracked... entities) {
        send(admin, HttpMethod.PUT, "/members/" + userId + "/entity-access",
                Stream.of(entities).map(entity -> Map.of("entityId", entity.entityId())).toList()).expectStatus().isNoContent();
    }

    private void remove(Session admin, Session member) {
        send(admin, HttpMethod.DELETE, "/members/" + member.userId(), null).expectStatus().isNoContent();
    }

    private void change(Session admin, Session member, Map<String, Object> changes) {
        change(admin, member.userId().toString(), changes);
    }

    private void change(Session admin, String userId, Map<String, Object> changes) {
        patch(admin, "/members/" + userId, changes).expectStatus().isNoContent();
    }

    private String invite(Session admin) {
        var email = UUID.randomUUID() + "@example.com";
        invite(admin, email, true);
        return email;
    }

    private void invite(Session admin, String email, boolean allEntities) {
        post(admin, "/members", Map.of("email", email, "firstName", "Ana", "lastName", "Macuácua", "role", "VIEWER",
                "allEntities", allEntities)).expectStatus().isCreated();
    }

    private static String email(Session person) {
        return IDENTITIES.find(person.userId()).orElseThrow().email();
    }

    private String invitationOf(Session admin, String email) {
        List<String> ids = read(get(admin, "/members"), "$[?(@.email == '" + email + "')].userId");
        return ids.getFirst();
    }

    private void suspension(Session session, HttpMethod method) {
        asPlatformAdministrator(method, "/platform/organizations/" + session.organizationId() + "/suspension", null).expectStatus().isNoContent();
    }

    private List<String> entities(Session session) {
        return read(get(session, "/entities").expectStatus().isOk(), "$[*].id");
    }

    private List<Instant> positions(Session session, Tracked truck, Instant around) {
        List<String> times = read(history(session, truck.entityId(), around.minusSeconds(10_000), around.plusSeconds(100), "OPERATIONS").expectStatus().isOk(), "$[*].recordedAt");
        return times.stream().map(Instant::parse).toList();
    }

    private List<String> actions(Session session) {
        return read(get(session, "/audit-events"), "$.items[*].action");
    }
}
