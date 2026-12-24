package com.utp.integrations.internal;

import java.time.Duration;
import java.util.Map;

import com.utp.audit.Erasures;
import com.utp.organization.Organizations;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Deletes from Traccar what was erased in UTP, and keeps trying until it is gone. */
@Component
class TraccarErasure {

    private static final Logger log = LoggerFactory.getLogger(TraccarErasure.class);

    private final TraccarClient traccar;
    private final Erasures erasures;
    private final Organizations organizations;

    TraccarErasure(TraccarClient traccar, Erasures erasures, Organizations organizations) {
        this.traccar = traccar;
        this.erasures = erasures;
        this.organizations = organizations;
    }

    @Scheduled(initialDelayString = "${utp.jobs.initial-delay:PT20S}", fixedDelayString = "PT30S")
    void erase() {
        organizations.forEachOutsideTransaction(() -> {
            var due = erasures.dueInProvider();
            if (due.isEmpty()) {
                return;
            }
            attempt(() -> {
                var devices = traccar.devices();
                due.forEach(period -> attempt(() -> erase(period, devices)));
            });
        });
    }

    private static void attempt(Runnable work) {
        try {
            work.run();
        } catch (RuntimeException e) {
            log.warn("Erasing in Traccar failed and will be tried again: {}", e.getClass().getSimpleName());
        }
    }

    private void erase(Erasures.ProviderPeriod period, Map<String, Long> devices) {
        var device = devices.get(period.externalId());
        // Traccar holds nothing about a tracker it does not know.
        if (device != null) {
            // Traccar includes the end, which in UTP already belongs to whatever carried the tracker next.
            traccar.deletePositions(device, period.from(), period.to().minusMillis(1));
            // A clock that runs ahead puts what was received in the period after it. Traccar refuses more than a day.
            traccar.positions(device, period.to(), period.to().plus(Duration.ofDays(1))).stream()
                    .filter(position -> !position.serverTime().toInstant().isBefore(period.from())
                            && position.serverTime().toInstant().isBefore(period.to()))
                    .forEach(position -> traccar.deletePosition(position.id()));
        }
        erasures.erasedInProvider(period);
    }
}
