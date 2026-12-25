package com.utp.alerts.internal;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;

import com.utp.fleet.EntityAccess;
import com.utp.fleet.EntitySettings;
import com.utp.geofencing.Crossings;
import com.utp.organization.Emails;
import com.utp.organization.IdentityProvider;
import com.utp.organization.Organizations;
import com.utp.organization.Tenant;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Sends each new alert to the members who want it. Everything about them is checked at the moment of sending. */
@Component
class AlertEmails {

    private static final Logger log = LoggerFactory.getLogger(AlertEmails.class);
    private static final Duration RETRY_AFTER = Duration.ofMinutes(5);
    private static final Duration GIVE_UP_AFTER = Duration.ofHours(24);

    private record Due(UUID id, UUID entityId, String type, UUID geofenceId, Instant occurredAt) {
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final Organizations organizations;
    private final EntityAccess access;
    private final EntitySettings entities;
    private final Crossings crossings;
    private final IdentityProvider identities;
    private final Emails emails;
    private final Clock clock;
    private final String from;
    private final String publicUrl;

    AlertEmails(JdbcClient jdbc, TransactionTemplate transaction, Organizations organizations, EntityAccess access,
            EntitySettings entities, Crossings crossings, IdentityProvider identities, Emails emails, Clock clock,
            @Value("${utp.mail-from}") String from, @Value("${utp.public-url}") String publicUrl) {
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.organizations = organizations;
        this.access = access;
        this.entities = entities;
        this.crossings = crossings;
        this.identities = identities;
        this.emails = emails;
        this.clock = clock;
        this.from = from;
        this.publicUrl = publicUrl;
    }

    @Scheduled(initialDelayString = "${utp.jobs.initial-delay:PT1M}", fixedDelayString = "PT10S")
    void send() {
        // Without one long transaction, because every email waits for other systems.
        organizations.forEachOutsideTransaction(() -> due().forEach(this::send));
    }

    private List<Due> due() {
        return transaction.execute(status -> organizations.suspensions().active() ? List.of() : jdbc.sql("""
                        SELECT id, entity_id, type, geofence_id, occurred_at FROM alert
                        WHERE email_due_at <= ? AND created_at > ? ORDER BY email_due_at LIMIT 100
                        """)
                // Alerts also grow too old while nobody tries, as during a suspension.
                .params(Timestamp.from(clock.instant()), Timestamp.from(clock.instant().minus(GIVE_UP_AFTER))).query(Due.class).list());
    }

    private void send(Due alert) {
        boolean failed = false;
        for (var member : organizations.alertEmailRecipients()) {
            try {
                if (sees(member, alert)) {
                    send(alert, member.userId());
                }
            } catch (RuntimeException e) {
                failed = true;
                // Only the kind of failure: another system's message may be about the person.
                log.warn("An email about alert {} was not sent: {}", alert.id(),
                        e instanceof Emails.NotSent ? e.getMessage() : e.getClass().getSimpleName());
            }
        }
        // Due again after a failure, unless the alert is so old that the news has lost its value.
        var next = failed ? Timestamp.from(clock.instant().plus(RETRY_AFTER)) : null;
        transaction.executeWithoutResult(status -> jdbc.sql("""
                        UPDATE alert SET email_due_at = CASE WHEN created_at > :oldest THEN CAST(:next AS timestamptz) END WHERE id = :id
                        """)
                .param("oldest", Timestamp.from(clock.instant().minus(GIVE_UP_AFTER))).param("next", next)
                .param("id", alert.id()).update());
    }

    private void send(Due alert, UUID userId) {
        transaction.executeWithoutResult(status -> {
            var first = jdbc.sql("INSERT INTO alert_email (organization_id, alert_id, user_id, sent_at) VALUES (?, ?, ?, ?) ON CONFLICT DO NOTHING")
                    .params(Tenant.id(), alert.id(), userId, Timestamp.from(clock.instant())).update() == 1;
            if (first) {
                // A failure undoes the row above, so the member is tried again.
                var person = identities.find(userId);
                // Asked again, because the emails before this one may have taken long.
                if (organizations.suspensions().active()) {
                    throw new IllegalStateException("Suspended meanwhile");
                }
                if (organizations.alertEmailRecipients().stream().anyMatch(member -> member.userId().equals(userId) && sees(member, alert))) {
                    person.ifPresent(found -> emails.send(message(alert, found.email())));
                }
            }
        });
    }

    private boolean sees(Organizations.Recipient member, Due alert) {
        return access.visibleTo(member.userId(), member.allEntities()).contains(alert.entityId());
    }

    private SimpleMailMessage message(Due alert, String address) {
        var geofence = alert.geofenceId() == null ? "" : crossings.geofenceName(alert.geofenceId());
        var what = oneLine(entities.name(alert.entityId()) + " " + switch (alert.type()) {
            case "GEOFENCE_ENTERED" -> "entrou em " + geofence;
            case "GEOFENCE_EXITED" -> "saiu de " + geofence;
            case "OFFLINE" -> "deixou de comunicar";
            case "OVERSPEED" -> "excedeu o limite de velocidade";
            case "LOW_BATTERY" -> "tem a bateria fraca";
            default -> throw new IllegalStateException(alert.type());
        });
        var time = DateTimeFormatter.ofPattern("dd/MM/yyyy 'às' HH:mm").withZone(organizations.timeZone()).format(alert.occurredAt());
        var message = new SimpleMailMessage();
        message.setFrom(from);
        message.setTo(address);
        message.setSubject("Alerta: " + what);
        message.setText("""
                %s em %s.

                Ver os alertas: %s#/alerts

                Pode deixar de receber estes emails na página dos alertas.
                """.formatted(what, time, publicUrl));
        return message;
    }

    private static String oneLine(String text) {
        return text.replaceAll("\\p{Cntrl}+", " ");
    }
}
