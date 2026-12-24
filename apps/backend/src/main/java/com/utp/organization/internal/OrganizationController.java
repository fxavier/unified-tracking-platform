package com.utp.organization.internal;

import java.time.ZoneId;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.utp.organization.Role;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1")
class OrganizationController {

    record NewOrganization(@NotBlank @Size(max = 200) String name, ZoneId timeZone, @NotNull @Valid Administrator administrator) {
    }

    record Administrator(@NotBlank @Email String email, @NotBlank String firstName, @NotBlank String lastName) {
    }

    record OrganizationChanges(@Pattern(regexp = ".*\\S.*") @Size(max = 200) String name, ZoneId timeZone,
            @Min(30) @Max(365) Integer retentionDays) {
    }

    record Me(String name, boolean platformAdministrator, List<MyOrganization> organizations,
            List<MyOrganization> supported) {
    }

    /** @param role null for an organization that is only being supported */
    record MyOrganization(UUID id, String name, String timeZone, String status, Role role, Set<String> permissions) {
    }

    private final OrganizationService service;

    OrganizationController(OrganizationService service) {
        this.service = service;
    }

    @GetMapping("/me")
    @PreAuthorize("isAuthenticated()")
    Me me(@AuthenticationPrincipal Jwt jwt) {
        var userId = UUID.fromString(jwt.getSubject());
        var mine = TokenClaims.organizations(jwt).stream()
                .flatMap(id -> service.membership(id, userId).stream())
                .map(m -> new MyOrganization(m.organization().id(), m.organization().name(), m.organization().timeZone(),
                        m.organization().status(), m.role(), m.role().permissions()))
                .toList();
        var staff = TokenClaims.isPlatformAdministrator(jwt);
        var supported = !staff ? List.<MyOrganization>of() : service.supported().stream()
                .filter(organization -> mine.stream().noneMatch(own -> own.id().equals(organization.id())))
                .map(organization -> new MyOrganization(organization.id(), organization.name(), organization.timeZone(),
                        organization.status(), null, SupportAccess.PERMISSIONS))
                .toList();
        return new Me(jwt.getClaimAsString("name"), staff, mine, supported);
    }

    @GetMapping("/platform/organizations")
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    List<OrganizationService.PlatformView> all() {
        return service.all();
    }

    @PostMapping("/platform/organizations")
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    @ResponseStatus(HttpStatus.CREATED)
    OrganizationView create(@AuthenticationPrincipal Jwt jwt, @Valid @RequestBody NewOrganization request) {
        var admin = request.administrator();
        return service.create(UUID.fromString(jwt.getSubject()), request.name(),
                request.timeZone() == null ? ZoneId.of("Africa/Maputo") : region(request.timeZone()),
                admin.email(), admin.firstName(), admin.lastName());
    }

    @PostMapping("/platform/organizations/{id}/suspension")
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void suspend(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        service.suspend(UUID.fromString(jwt.getSubject()), id);
    }

    @DeleteMapping("/platform/organizations/{id}/suspension")
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void reactivate(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
        service.reactivate(UUID.fromString(jwt.getSubject()), id);
    }

    @GetMapping("/organization")
    @PreAuthorize("hasAuthority('organization:read')")
    OrganizationView current() {
        return service.current();
    }

    @PatchMapping("/organization")
    @PreAuthorize("hasAuthority('organization:update')")
    OrganizationView update(@Valid @RequestBody OrganizationChanges changes) {
        return service.update(changes.name(), changes.timeZone() == null ? null : region(changes.timeZone()), changes.retentionDays());
    }

    /** Java also accepts offsets such as GMT+2, which browsers do not know. */
    private static ZoneId region(ZoneId zone) {
        var id = zone.getId();
        if (id.equals("UTC") || id.contains("/") && ZoneId.getAvailableZoneIds().contains(id)) {
            return zone;
        }
        throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The time zone must be a region, such as Africa/Maputo, or UTC");
    }
}
