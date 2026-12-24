package com.utp.organization.internal;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

import org.springframework.security.oauth2.jwt.Jwt;

/** Reads what Keycloak asserts about a person. The claims are defined in the realm configuration. */
final class TokenClaims {

    private TokenClaims() {
    }

    /** The claim looks like {@code {"alias": {"id": "..."}}}, possibly wrapped in a list. */
    static List<UUID> organizations(Jwt jwt) {
        Object claim = jwt.getClaims().get("utp_organizations");
        Stream<?> parts = claim instanceof Collection<?> list ? list.stream() : Stream.ofNullable(claim);
        return parts.filter(Map.class::isInstance)
                .flatMap(part -> ((Map<?, ?>) part).values().stream())
                .filter(Map.class::isInstance)
                .map(organization -> ((Map<?, ?>) organization).get("id"))
                .filter(String.class::isInstance)
                .map(id -> UUID.fromString((String) id))
                .distinct()
                .toList();
    }

    static boolean isPlatformAdministrator(Jwt jwt) {
        return jwt.getClaims().get("realm_access") instanceof Map<?, ?> access
                && access.get("roles") instanceof Collection<?> roles && roles.contains("platform-admin");
    }
}
