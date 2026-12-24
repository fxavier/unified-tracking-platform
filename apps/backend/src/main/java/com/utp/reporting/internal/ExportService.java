package com.utp.reporting.internal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;

import com.utp.audit.EntityDataHolder;
import com.utp.audit.Erasure;
import com.utp.fleet.EntityAccess;
import com.utp.organization.Organizations;
import com.utp.organization.Tenant;
import com.utp.tracking.Position;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Files leave UTP through a link that nobody can guess and that soon stops working: when its time is over, or as soon as
 * the person it was made for may no longer have the file.
 */
@Component
class ExportService implements EntityDataHolder {

    record Link(String path, Instant expiresAt) {
    }

    record File(String name, byte[] content) {
    }

    private record Stored(UUID entityId, UUID madeBy, UUID sentTo, File file) {
    }

    private static final Duration LINK_LASTS = Duration.ofMinutes(15);
    private static final Duration FILE_LASTS = Duration.ofHours(24);
    private static final SecureRandom RANDOM = new SecureRandom();

    private final JdbcClient jdbc;
    private final Organizations organizations;
    private final EntityAccess access;
    private final Clock clock;

    ExportService(JdbcClient jdbc, Organizations organizations, EntityAccess access, Clock clock) {
        this.jdbc = jdbc;
        this.organizations = organizations;
        this.access = access;
        this.clock = clock;
    }

    /** For the member who makes the export. */
    @Transactional
    public Link save(UUID madeBy, UUID entityId, Instant from, Instant to, String name, String csv) {
        return save(madeBy, null, entityId, from, to, name, csv, LINK_LASTS);
    }

    /**
     * For an administrator who is sent a privacy export. Each needs a link of their own, which ends with their access
     * and not with a colleague's. The link in an email has to last longer than one on the screen.
     */
    // ponytail: a copy of the file for each administrator. Move the links to a table of their own if files get large.
    @Transactional
    public Link saveForAdministrator(UUID sentTo, UUID entityId, Instant from, Instant to, String name, String csv) {
        return save(null, sentTo, entityId, from, to, name, csv, FILE_LASTS);
    }

    private Link save(UUID madeBy, UUID sentTo, UUID entityId, Instant from, Instant to, String name, String csv, Duration linkLasts) {
        var now = clock.instant();
        var bytes = new byte[32];
        RANDOM.nextBytes(bytes);
        var token = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        jdbc.sql("""
                        INSERT INTO export_file (id, organization_id, entity_id, period, name, content, link_hash, created_at, link_expires_at, made_by, sent_to)
                        VALUES (?, ?, ?, tstzrange(?, ?), ?, ?, ?, ?, ?, ?, ?)
                        """)
                .params(UUID.randomUUID(), Tenant.id(), entityId, Timestamp.from(from), Timestamp.from(to), name,
                        csv.getBytes(StandardCharsets.UTF_8), hash(token), Timestamp.from(now), Timestamp.from(now.plus(linkLasts)), madeBy, sentTo)
                .update();
        return new Link("/downloads/" + Tenant.id() + "/" + token, now.plus(linkLasts));
    }

    @Transactional(readOnly = true)
    public Optional<File> open(String token) {
        return jdbc.sql("SELECT entity_id, made_by, sent_to, name, content FROM export_file WHERE link_hash = ? AND link_expires_at > ?")
                .params(hash(token), Timestamp.from(clock.instant()))
                .query((row, number) -> new Stored(row.getObject("entity_id", UUID.class), row.getObject("made_by", UUID.class),
                        row.getObject("sent_to", UUID.class), new File(row.getString("name"), row.getBytes("content"))))
                .optional().filter(this::allowed).map(Stored::file);
    }

    /**
     * A member could still make the export: the same conditions as for a request to do so. A privacy export exists
     * because of a suspension, so for that only being an administrator counts.
     */
    private boolean allowed(Stored export) {
        if (export.sentTo() != null) {
            return organizations.administrators().contains(export.sentTo());
        }
        return export.madeBy() != null && !organizations.suspensions().active()
                && organizations.member(export.madeBy()).filter(member -> member.permissions().contains("reports:export")
                        && access.visibleTo(member.userId(), member.allEntities()).contains(export.entityId())).isPresent();
    }

    @Scheduled(initialDelayString = "${utp.jobs.initial-delay:PT1M}", fixedDelayString = "PT15M")
    public void deleteOldFiles() {
        organizations.forEach(() -> jdbc.sql("DELETE FROM export_file WHERE created_at < ?")
                .param(Timestamp.from(clock.instant().minus(FILE_LASTS))).update());
    }

    @Override
    public void erase(Erasure erasure) {
        jdbc.sql("DELETE FROM export_file WHERE entity_id = ? AND period && tstzrange(?, ?)")
                .params(erasure.entityId(), Timestamp.from(erasure.from()), Timestamp.from(erasure.to())).update();
    }

    // Semicolons, decimal commas and a byte order mark: what a spreadsheet set to Portuguese opens correctly.
    // Nothing typed by a person is written, so no cell can hold a formula.
    String trips(List<Trip> trips) {
        var time = timeFormat();
        var csv = new StringBuilder("\uFEFFInício;Fim;Em curso;Distância (km);Distância estimada;Latitude inicial;Longitude inicial;Latitude final;Longitude final\r\n");
        for (var trip : trips) {
            csv.append(time.format(trip.startedAt())).append(';').append(time.format(trip.endedAt())).append(';')
                    .append(yesOrNo(trip.inProgress())).append(';')
                    .append(String.format(Locale.forLanguageTag("pt"), "%.1f", trip.distanceMeters() / 1000.0)).append(';')
                    .append(yesOrNo(trip.estimated())).append(';')
                    .append(number(trip.startLatitude())).append(';').append(number(trip.startLongitude())).append(';')
                    .append(number(trip.endLatitude())).append(';').append(number(trip.endLongitude())).append("\r\n");
        }
        return csv.toString();
    }

    String positions(List<Position> positions) {
        var time = timeFormat();
        var csv = new StringBuilder("\uFEFFData;Latitude;Longitude;Precisão (m);Velocidade (km/h);Rumo;Bateria (%);Ignição;Conta-quilómetros (m)\r\n");
        for (var position : positions) {
            csv.append(time.format(position.recordedAt())).append(';').append(number(position.latitude())).append(';')
                    .append(number(position.longitude())).append(';').append(number(position.accuracyMeters())).append(';')
                    .append(number(position.speedKmh())).append(';').append(number(position.heading())).append(';')
                    .append(number(position.batteryPercentage())).append(';')
                    .append(position.ignition() == null ? "" : yesOrNo(position.ignition())).append(';')
                    .append(number(position.odometerMeters())).append("\r\n");
        }
        return csv.toString();
    }

    private DateTimeFormatter timeFormat() {
        return DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(organizations.timeZone());
    }

    private static String number(Number value) {
        return value == null ? "" : value.toString().replace('.', ',');
    }

    private static String yesOrNo(boolean value) {
        return value ? "Sim" : "Não";
    }

    private static byte[] hash(String token) {
        try {
            return MessageDigest.getInstance("SHA-256").digest(token.getBytes(StandardCharsets.UTF_8));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
