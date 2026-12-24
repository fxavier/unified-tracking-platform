package com.utp.fleet.internal;

import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/entities")
class EntityController {

    private final EntityService service;

    EntityController(EntityService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('fleet:read')")
    List<EntityView> all() {
        return service.all();
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAuthority('fleet:read')")
    EntityView get(@PathVariable UUID id) {
        return service.get(id);
    }

    @PostMapping
    @PreAuthorize("hasAuthority('fleet:manage')")
    @ResponseStatus(HttpStatus.CREATED)
    EntityView create(@Valid @RequestBody EntityDetails details) {
        return service.create(details);
    }

    @PutMapping("/{id}")
    @PreAuthorize("hasAuthority('fleet:manage')")
    EntityView update(@PathVariable UUID id, @Valid @RequestBody EntityDetails details) {
        return service.update(id, details);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasAuthority('privacy:manage')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable UUID id) {
        service.delete(id);
    }

    @PostMapping("/{id}/archive")
    @PreAuthorize("hasAuthority('fleet:manage')")
    EntityView archive(@PathVariable UUID id) {
        return service.archive(id);
    }

    @PostMapping("/{id}/unarchive")
    @PreAuthorize("hasAuthority('fleet:manage')")
    EntityView unarchive(@PathVariable UUID id) {
        return service.unarchive(id);
    }
}
