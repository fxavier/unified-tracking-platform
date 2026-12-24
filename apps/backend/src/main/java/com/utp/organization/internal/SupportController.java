package com.utp.organization.internal;

import java.time.Instant;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/support-access")
@ResponseStatus(HttpStatus.NO_CONTENT)
class SupportController {

    /** @param until null while UTP's staff have no access */
    record State(Instant until) {
    }

    private final SupportAccess support;

    SupportController(SupportAccess support) {
        this.support = support;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('organization:update')")
    @ResponseStatus(HttpStatus.OK)
    State state() {
        return new State(support.until().orElse(null));
    }

    @PostMapping
    @PreAuthorize("hasAuthority('organization:update')")
    void grant() {
        support.grant();
    }

    @DeleteMapping
    @PreAuthorize("hasAuthority('organization:update')")
    void end() {
        support.end();
    }
}
