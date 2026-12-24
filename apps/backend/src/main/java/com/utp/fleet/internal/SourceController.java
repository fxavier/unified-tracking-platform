package com.utp.fleet.internal;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.utp.fleet.internal.AssignmentRepository.AssignmentView;
import com.utp.fleet.internal.AssignmentRepository.SourceView;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/sources")
class SourceController {

    record NewSource(@NotNull @Pattern(regexp = "[A-Za-z0-9._-]{4,64}") String externalId, @Size(max = 80) String model) {
    }

    record NewAssignment(@NotNull UUID entityId, Instant from) {
    }

    record AssignmentEnd(Instant to) {
    }

    record Created(UUID id) {
    }

    private final SourceService service;

    SourceController(SourceService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('fleet:read')")
    List<SourceView> all() {
        return service.all();
    }

    @PostMapping
    @PreAuthorize("hasAuthority('fleet:manage')")
    @ResponseStatus(HttpStatus.CREATED)
    Created register(@Valid @RequestBody NewSource source) {
        return new Created(service.register(source.externalId(), source.model()));
    }

    @PostMapping("/{id}/revoke")
    @PreAuthorize("hasAuthority('fleet:manage')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void revoke(@PathVariable UUID id) {
        service.revoke(id);
    }

    @GetMapping("/{id}/assignments")
    @PreAuthorize("hasAuthority('fleet:read')")
    List<AssignmentView> assignments(@PathVariable UUID id) {
        return service.assignments(id);
    }

    @PostMapping("/{id}/assignments")
    @PreAuthorize("hasAuthority('fleet:manage')")
    @ResponseStatus(HttpStatus.CREATED)
    Created assign(@PathVariable UUID id, @Valid @RequestBody NewAssignment assignment) {
        return new Created(service.assign(id, assignment.entityId(), assignment.from()));
    }

    @PostMapping("/{id}/assignments/{assignmentId}/end")
    @PreAuthorize("hasAuthority('fleet:manage')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void end(@PathVariable UUID id, @PathVariable UUID assignmentId, @RequestBody AssignmentEnd end) {
        service.endAssignment(id, assignmentId, end.to());
    }
}
