package com.utp.integrations.internal;

import java.util.List;

import com.utp.tracking.PositionIngestion;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/** Receives positions from Traccar over the private network. The public proxy does not route to this path. */
@RestController
class TraccarController {

    private final PositionIngestion ingestion;

    TraccarController(PositionIngestion ingestion) {
        this.ingestion = ingestion;
    }

    @PostMapping("/internal/ingest/traccar")
    @PreAuthorize("permitAll()")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void receive(@RequestBody TraccarMessage message) {
        ingestion.ingest(List.of(message.position().toIncoming(message.device().uniqueId())));
    }
}
