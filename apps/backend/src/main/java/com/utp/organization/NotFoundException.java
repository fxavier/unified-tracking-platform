package com.utp.organization;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** Something requested by identifier does not exist for this member. Each case is audited (FR-001). */
public class NotFoundException extends ResponseStatusException {

    private final UUID id;

    public NotFoundException(UUID id) {
        super(HttpStatus.NOT_FOUND);
        this.id = id;
    }

    public UUID id() {
        return id;
    }
}
