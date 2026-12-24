package com.utp.audit;

import java.sql.Timestamp;
import java.sql.Types;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** Records who did what. Never pass coordinates or free text. */
@Component
public class Audit {

    private final JdbcClient jdbc;
    private final Clock clock;

    Audit(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    @Transactional
    public void record(UUID organizationId, UUID actorId, String action) {
        record(organizationId, actorId, action, null);
    }

    @Transactional
    public void record(UUID organizationId, UUID actorId, String action, UUID entityId) {
        insert(organizationId, actorId, action, entityId, null, null, null);
    }

    /** For something that goes on for a while: records it unless the same person was recorded doing it since the given time. */
    @Transactional
    public void recordUnlessSince(UUID organizationId, UUID actorId, String action, Instant since) {
        if (!jdbc.sql("SELECT EXISTS (SELECT 1 FROM audit_event WHERE actor_id = ? AND action = ? AND occurred_at > ?)")
                .params(actorId, action, Timestamp.from(since)).query(Boolean.class).single()) {
            record(organizationId, actorId, action);
        }
    }

    /** Someone looked at, exported or erased where an entity was during a period. */
    @Transactional
    public void recordView(UUID organizationId, UUID actorId, String action, UUID entityId, Instant from, Instant to,
            Purpose purpose) {
        insert(organizationId, actorId, action, entityId, from, to, purpose);
    }

    /** Who is signed in, if it is the person the record is about. Names nobody else, and nobody in scheduled work. */
    private static Optional<Authentication> signedIn(UUID actorId) {
        return Optional.ofNullable(SecurityContextHolder.getContext().getAuthentication())
                .filter(person -> person.getPrincipal() instanceof Jwt jwt && actorId != null && actorId.toString().equals(jwt.getSubject()));
    }

    private void insert(UUID organizationId, UUID actorId, String action, UUID entityId, Instant from, Instant to,
            Purpose purpose) {
        var person = signedIn(actorId);
        // From the token, so that it needs no answer from Keycloak and is kept after the person has left.
        var name = person.map(signedIn -> ((Jwt) signedIn.getPrincipal()).getClaimAsString("name")).orElse(null);
        boolean staff = person.filter(signedIn -> signedIn.getAuthorities().contains(new SimpleGrantedAuthority("ROLE_PLATFORM_ADMIN")))
                .isPresent();
        jdbc.sql("""
                        INSERT INTO audit_event (id, organization_id, actor_id, action, entity_id, period, purpose, occurred_at, staff_name, member_name)
                        VALUES (:id, :organization, :actor, :action, :entity,
                            CASE WHEN CAST(:to AS timestamptz) IS NOT NULL THEN tstzrange(:from, :to) END, :purpose, :now, :staff, :member)
                        """)
                .param("id", UUID.randomUUID()).param("organization", organizationId).param("actor", actorId)
                .param("action", action).param("entity", entityId)
                .param("from", from == null ? null : from.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("to", to == null ? null : to.atOffset(ZoneOffset.UTC), Types.TIMESTAMP_WITH_TIMEZONE)
                .param("purpose", purpose == null ? null : purpose.name()).param("now", Timestamp.from(clock.instant()))
                // Kept apart, because the organization has to see which of them work for UTP.
                .param("staff", staff ? name : null).param("member", staff ? null : name)
                .update();
    }
}
