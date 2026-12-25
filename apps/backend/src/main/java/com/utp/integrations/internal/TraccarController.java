package com.utp.integrations.internal;

import java.util.List;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;

import com.utp.tracking.PositionIngestion;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

/** Receives positions from Traccar over the private network. The public proxy does not route to this path. */
@RestController
class TraccarController {

    private final PositionIngestion ingestion;
    /**
     * Traccar forwards all that a tracker delivers at once, and positions of one tracker wait for each other. Only as many as
     * half of the database connections may do so, or none would be left for members. This is not a strict half: a position
     * that raises or ends an alert needs a second connection for a moment, because the alert is written in a transaction of
     * its own while the first is still held. All organizations share these places.
     */
    private final Semaphore places;

    TraccarController(PositionIngestion ingestion, @Value("${spring.datasource.hikari.maximum-pool-size:10}") int connections) {
        this.ingestion = ingestion;
        this.places = new Semaphore(Math.max(1, connections / 2), true);
    }

    @PostMapping("/internal/ingest/traccar")
    @PreAuthorize("permitAll()")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void receive(@RequestBody TraccarMessage message) throws InterruptedException {
        // Traccar waits 5 seconds for an answer (client.readTimeout), which leaves 2 for the work itself. It tries again
        // later, and reconciliation finds what it gives up.
        if (!places.tryAcquire(3, TimeUnit.SECONDS)) {
            throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE);
        }
        try {
            ingestion.ingest(List.of(message.position().toIncoming(message.device().uniqueId())));
        } finally {
            places.release();
        }
    }
}
