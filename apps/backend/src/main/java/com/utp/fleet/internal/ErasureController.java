package com.utp.fleet.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.utp.audit.Erasures;
import com.utp.fleet.EntityAccess;
import com.utp.fleet.EntityErasures;
import com.utp.fleet.EntitySettings;
import com.utp.organization.CurrentMember;
import com.utp.organization.Organizations;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class ErasureController {

    /** Without {@code from} it starts at the beginning, and without {@code to} it ends now. */
    record Period(Instant from, Instant to) {
    }

    record Accepted(UUID id) {
    }

    private final EntityErasures requests;
    private final Erasures erasures;
    private final EntityAccess access;
    private final EntitySettings entities;
    private final Organizations organizations;

    ErasureController(EntityErasures requests, Erasures erasures, EntityAccess access,
            EntitySettings entities, Organizations organizations) {
        this.entities = entities;
        this.organizations = organizations;
        this.requests = requests;
        this.erasures = erasures;
        this.access = access;
    }

    @PostMapping("/entities/{id}/erasure")
    @PreAuthorize("hasAuthority('privacy:manage')")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Accepted erase(@PathVariable UUID id, @RequestBody Period period) {
        access.requireVisible(id);
        return new Accepted(requests.request(CurrentMember.get().userId(), id, period.from(), period.to()));
    }

    /** @param entity its exact name or plate, because staff may not see the organization's list */
    record PrivacyErasure(@NotBlank String entity, Instant from, Instant to) {
    }

    /** A privacy request must not wait until a suspended organization pays. */
    @PostMapping("/platform/organizations/{organizationId}/erasures")
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    @ResponseStatus(HttpStatus.ACCEPTED)
    Accepted eraseForSuspended(@PathVariable UUID organizationId, @Valid @RequestBody PrivacyErasure request,
            @AuthenticationPrincipal Jwt jwt) {
        return organizations.callInSuspended(organizationId, () -> new Accepted(requests.request(
                UUID.fromString(jwt.getSubject()), entities.find(request.entity()), request.from(), request.to())));
    }

    @GetMapping("/erasures")
    @PreAuthorize("hasAuthority('privacy:manage')")
    List<Erasures.Status> all() {
        return erasures.all();
    }
}
