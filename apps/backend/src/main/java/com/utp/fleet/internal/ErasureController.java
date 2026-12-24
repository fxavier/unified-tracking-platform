package com.utp.fleet.internal;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.utp.audit.Erasures;
import com.utp.fleet.EntityAccess;
import com.utp.fleet.EntityErasures;
import com.utp.organization.CurrentMember;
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

    ErasureController(EntityErasures requests, Erasures erasures, EntityAccess access) {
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

    @GetMapping("/erasures")
    @PreAuthorize("hasAuthority('privacy:manage')")
    List<Erasures.Status> all() {
        return erasures.all();
    }
}
