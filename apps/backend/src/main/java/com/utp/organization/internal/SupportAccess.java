package com.utp.organization.internal;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import com.utp.audit.Audit;
import com.utp.audit.Removal;
import com.utp.audit.Removals;
import com.utp.audit.RepeatableRemoval;
import com.utp.organization.CurrentMember;
import com.utp.organization.Tenant;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

/** Lets UTP's own staff look at one organization for a short time, after its administrator has agreed (ADR-0020). */
@Service
class SupportAccess implements RepeatableRemoval {

    static final Set<String> PERMISSIONS = Set.of("fleet:read", "tracking:read", "tracking:read_history",
            "geofence:read", "alerts:read", "reports:read");

    /** Pages ask again every few seconds, which is still one look. */
    private static final Duration ONE_LOOK = Duration.ofMinutes(10);
    private static final Duration LASTS = Duration.ofHours(24);

    /** Everything staff can open, and how it is audited. A new endpoint stays closed to them until it is added here. */
    private static final Map<String, String> VIEWS = Map.of(
            "/api/v1/tracking/latest", "MAP_VIEWED",
            "/api/v1/alerts", "ALERTS_VIEWED",
            "/api/v1/entities", "FLEET_VIEWED",
            "/api/v1/sources", "FLEET_VIEWED",
            "/api/v1/geofences", "GEOFENCES_VIEWED",
            "/api/v1/crossings", "GEOFENCES_VIEWED");

    /** These record each request themselves, with its period and purpose. */
    private static final Pattern AUDITED_ELSEWHERE = Pattern.compile("/api/v1/(reports/trips|tracking/entities/[^/]+/history)");

    private static final String KIND = "SUPPORT";

    record End(Instant endedAt) {
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;
    private final Audit audit;
    private final Clock clock;
    private final Removals removals;

    SupportAccess(JdbcClient jdbc, TransactionTemplate transaction, Audit audit, Clock clock, Removals removals) {
        this.removals = removals;
        this.jdbc = jdbc;
        this.transaction = transaction;
        this.audit = audit;
        this.clock = clock;
    }

    /** @return until when staff may look at the current organization, if they may */
    Optional<Instant> until() {
        return transaction.execute(status -> jdbc.sql("SELECT max(expires_at) FROM support_grant WHERE expires_at > ?")
                .param(Timestamp.from(clock.instant())).query(Timestamp.class).optional().map(Timestamp::toInstant));
    }

    void grant() {
        transaction.executeWithoutResult(status -> {
            if (until().isPresent()) {
                throw new ResponseStatusException(HttpStatus.CONFLICT, "Support already has access");
            }
            var now = clock.instant();
            jdbc.sql("INSERT INTO support_grant (id, organization_id, granted_at, expires_at) VALUES (?, ?, ?, ?)")
                    .params(UUID.randomUUID(), Tenant.id(), Timestamp.from(now), Timestamp.from(now.plus(LASTS))).update();
            audit.record(Tenant.id(), CurrentMember.get().userId(), "SUPPORT_ACCESS_GRANTED");
        });
    }

    void end() {
        transaction.executeWithoutResult(status -> {
            var now = clock.instant();
            var ended = jdbc.sql("SELECT id FROM support_grant WHERE expires_at > ? FOR UPDATE").param(Timestamp.from(now)).query(UUID.class).list();
            ended.forEach(id -> {
                end(id, now);
                removals.record(Tenant.id(), KIND, id, new End(now));
            });
            if (!ended.isEmpty()) {
                audit.record(Tenant.id(), CurrentMember.get().userId(), "SUPPORT_ACCESS_ENDED");
            }
        });
    }

    private boolean end(UUID id, Instant at) {
        return jdbc.sql("UPDATE support_grant SET expires_at = greatest(granted_at, :at) WHERE id = :id AND expires_at > greatest(granted_at, :at)")
                .param("at", Timestamp.from(at)).param("id", id).update() == 1;
    }

    @Override
    public String kind() {
        return KIND;
    }

    @Override
    public boolean repeat(Removal removal) {
        return end(removal.subject(), removals.state(removal, End.class).endedAt());
    }

    /** Refuses whatever is not a look at something staff may see, and records the look before it happens. */
    void view(UUID staff, String method, String path) {
        if (method.equals("GET") && AUDITED_ELSEWHERE.matcher(path).matches()) {
            return;
        }
        var action = VIEWS.get(path);
        if (!method.equals("GET") || action == null) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Support access is for looking only");
        }
        audit.recordUnlessSince(Tenant.id(), staff, action, clock.instant().minus(ONE_LOOK));
    }
}
