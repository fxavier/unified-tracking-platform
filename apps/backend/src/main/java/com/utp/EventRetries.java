package com.utp;

import java.time.Duration;

import org.springframework.modulith.events.IncompleteEventPublications;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Hands events to their listeners again when these failed, or when the backend stopped before they ran (ADR-014). */
@Component
class EventRetries {

    private final IncompleteEventPublications events;

    EventRetries(IncompleteEventPublications events) {
        this.events = events;
    }

    @Scheduled(initialDelayString = "${utp.jobs.initial-delay:PT1M}", fixedDelayString = "PT1M")
    void retry() {
        events.resubmitIncompletePublicationsOlderThan(Duration.ofMinutes(1));
    }
}
