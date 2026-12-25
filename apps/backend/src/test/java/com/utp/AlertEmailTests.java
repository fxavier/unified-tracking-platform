package com.utp;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;

import ch.qos.logback.classic.spi.ILoggingEvent;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;
import org.springframework.mail.SimpleMailMessage;

class AlertEmailTests extends HttpTest {

    @Test
    void goesToAdministratorsAndManagersUnlessTheyChooseOtherwise() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        var manager = member(admin, "MANAGER", true);
        var optedOut = member(admin, "MANAGER", true);
        var operator = member(admin, "OPERATOR", true);
        var optedIn = member(admin, "OPERATOR", true);
        var viewer = member(admin, "VIEWER", true);

        send(optedOut, HttpMethod.PUT, "/my-settings", Map.of("alertEmails", false)).expectStatus().isNoContent();
        patch(admin, "/members/" + optedIn.userId(), Map.of("alertEmails", true)).expectStatus().isNoContent();
        patch(admin, "/members/" + viewer.userId(), Map.of("alertEmails", true)).expectStatus().isBadRequest();
        send(viewer, HttpMethod.PUT, "/my-settings", Map.of("alertEmails", true)).expectStatus().isForbidden();
        assertThat(HttpTest.<Boolean>read(get(manager, "/my-settings"), "$.alertEmails")).isTrue();
        assertThat(HttpTest.<Boolean>read(get(operator, "/my-settings"), "$.alertEmails")).isFalse();
        assertThat(HttpTest.<List<Boolean>>read(get(admin, "/members"), "$[?(@.alertEmails == true)]")).hasSize(3);

        lowBattery(truck);
        sendEmails();
        for (var recipient : List.of(admin, manager, optedIn)) {
            assertThat(inbox(recipient)).hasSize(1);
        }
        for (var other : List.of(optedOut, operator, viewer)) {
            assertThat(inbox(other)).isEmpty();
        }
    }

    @Test
    void neverGoesToSomeoneWithoutAccessWhenItIsSent() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        var limited = member(admin, "MANAGER", false);
        var expired = member(admin, "MANAGER", false);
        send(admin, HttpMethod.PUT, "/members/" + expired.userId() + "/entity-access", List.of(Map.of("entityId", truck.entityId(),
                "expiresAt", clock.instant().plus(Duration.ofMinutes(1)).toString()))).expectStatus().isNoContent();
        var removed = member(admin, "MANAGER", true);
        var demoted = member(admin, "MANAGER", true);

        lowBattery(truck);
        send(admin, HttpMethod.DELETE, "/members/" + removed.userId(), null).expectStatus().isNoContent();
        patch(admin, "/members/" + demoted.userId(), Map.of("role", "VIEWER")).expectStatus().isNoContent();
        clock.advance(Duration.ofMinutes(2));
        sendEmails();

        assertThat(inbox(admin)).hasSize(1);
        for (var other : List.of(limited, expired, removed, demoted)) {
            assertThat(inbox(other)).isEmpty();
        }
    }

    @Test
    void whoLosesAccessWhileOthersAreBeingToldIsNotTold() {
        var admin = newOrganization();
        send(admin, HttpMethod.PUT, "/my-settings", Map.of("alertEmails", false)).expectStatus().isNoContent();
        var truck = trackedVehicle(admin);
        var managers = List.of(member(admin, "MANAGER", true), member(admin, "MANAGER", true));
        lowBattery(truck);
        mailbox.afterNext(first -> managers.stream().filter(manager -> !address(manager).equals(first)).forEach(other ->
                patch(admin, "/members/" + other.userId(), Map.of("role", "VIEWER")).expectStatus().isNoContent()));
        sendEmails();
        assertThat(managers).extracting(manager -> inbox(manager).size()).containsExactlyInAnyOrder(1, 0);
    }

    @Test
    void aSuspensionStopsTheEmailsThatWereAboutToBeSent() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        var manager = member(admin, "MANAGER", true);
        var suspension = "/platform/organizations/" + admin.organizationId() + "/suspension";
        lowBattery(truck);
        mailbox.afterNext(first -> asPlatformAdministrator(HttpMethod.POST, suspension, null).expectStatus().isNoContent());
        sendEmails();
        assertThat(List.of(admin, manager)).extracting(member -> inbox(member).size()).containsExactlyInAnyOrder(1, 0);

        // As for any alert from before a suspension that ends within a day.
        asPlatformAdministrator(HttpMethod.DELETE, suspension, null).expectStatus().isNoContent();
        clock.advance(Duration.ofMinutes(6));
        sendEmails();
        assertThat(List.of(admin, manager)).extracting(member -> inbox(member).size()).containsExactly(1, 1);
    }

    @Test
    void saysWhatHappenedWhereAndWhenWithoutCoordinates() {
        var admin = newOrganization();
        patch(admin, "/organization", Map.of("timeZone", "Asia/Tokyo")).expectStatus().isOk();
        var truck = track(admin, read(post(admin, "/entities", Map.of("name", "Hilux\r\nBcc: x@example.com",
                "vehicle", Map.of("plate", "AAA-1"))), "$.id"));
        var body = geofenceBody("Armazém", truck);
        body.put("alertOnExit", true);
        post(admin, "/geofences", body).expectStatus().isCreated();
        var left = clock.instant().minusSeconds(600);
        report(truck, left.minusSeconds(60), -25.9, 32.6);
        report(truck, left, -25.95, 32.6);
        report(truck, left.plusSeconds(60), -25.95, 32.6);
        sendEmails();

        var email = inbox(admin).getFirst();
        assertThat(email.getSubject()).isEqualTo("Alerta: Hilux Bcc: x@example.com saiu de Armazém");
        assertThat(email.getText()).contains("saiu de Armazém", "http://localhost:8080/#/alerts",
                DateTimeFormatter.ofPattern("dd/MM/yyyy 'às' HH:mm").withZone(ZoneId.of("Asia/Tokyo")).format(left))
                .doesNotContain("25.9").doesNotContain("32.6").doesNotContain("25,9");
    }

    @Test
    void aFailedDeliveryIsRetriedAndNobodyGetsTheSameAlertTwice() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        var manager = member(admin, "MANAGER", true);
        mailbox.refused.add(address(manager));
        lowBattery(truck);
        assertThat(logged("com.utp.alerts.internal.AlertEmails", this::sendEmails)).extracting(ILoggingEvent::getFormattedMessage)
                .singleElement().asString().endsWith(" was not sent: MailSendException");
        sendEmails();
        assertThat(inbox(admin)).hasSize(1);
        assertThat(inbox(manager)).isEmpty();

        mailbox.refused.clear();
        clock.advance(Duration.ofMinutes(6));
        sendEmails();
        sendEmails();
        lowBattery(truck);
        sendEmails();
        assertThat(inbox(admin)).hasSize(1);
        assertThat(inbox(manager)).hasSize(1);
    }

    @Test
    void aFailedDeliveryThatCannotBeUndoneNamesNobodyInTheLog() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        mailbox.refused.add(address(admin));
        lowBattery(truck);
        assertThat(failuresThatCannotBeUndone(this::sendEmails)).containsExactly("MailSendException");

        mailbox.refused.clear();
        clock.advance(Duration.ofMinutes(6));
        sendEmails();
        assertThat(inbox(admin)).hasSize(1);
    }

    @Test
    void aDeliveryThatKeepsFailingIsGivenUpAfterADay() {
        var admin = newOrganization();
        var truck = trackedVehicle(admin);
        mailbox.refused.add(address(admin));
        lowBattery(truck);
        sendEmails();
        clock.advance(Duration.ofHours(24));
        sendEmails();
        mailbox.refused.clear();
        clock.advance(Duration.ofHours(1));
        sendEmails();
        assertThat(inbox(admin)).isEmpty();
    }

    private void lowBattery(Tracked truck) {
        report(truck.imei(), clock.instant().minusSeconds(10).truncatedTo(java.time.temporal.ChronoUnit.HOURS), -25.9, 32.6,
                Map.of("attributes", Map.of("batteryLevel", 5))).expectStatus().isNoContent();
    }

    private void sendEmails() {
        runJob("AlertEmails.send");
    }

    private String address(Session session) {
        return identities.people.get(session.userId()).email();
    }

    private List<SimpleMailMessage> inbox(Session session) {
        return mailbox.to(address(session));
    }
}
