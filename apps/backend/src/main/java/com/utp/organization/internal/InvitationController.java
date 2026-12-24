package com.utp.organization.internal;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** For people who are not members yet, so without a selected organization. They see their invitations in {@code /me}. */
@RestController
@RequestMapping("/api/v1/invitations/{organizationId}")
@ResponseStatus(HttpStatus.NO_CONTENT)
class InvitationController {

    /** @param key from the link in the email; without one, the person was asked and agreed */
    record Answer(String key) {
    }

    private final Invitations invitations;

    InvitationController(Invitations invitations) {
        this.invitations = invitations;
    }

    @PostMapping
    @PreAuthorize("isAuthenticated()")
    void accept(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID organizationId, @RequestBody(required = false) Answer answer) {
        invitations.accept(organizationId, UUID.fromString(jwt.getSubject()), answer == null ? null : answer.key());
    }

    @DeleteMapping
    @PreAuthorize("isAuthenticated()")
    void refuse(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID organizationId) {
        invitations.refuse(organizationId, UUID.fromString(jwt.getSubject()));
    }
}
