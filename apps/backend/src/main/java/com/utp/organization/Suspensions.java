package com.utp.organization;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** When an organization was suspended, and what follows from that. */
public record Suspensions(List<Period> periods) {

    /** @param end null while it lasts */
    public record Period(Instant start, Instant end) {
    }

    private static final Duration RECORDING_CONTINUES = Duration.ofDays(30);

    public boolean active() {
        return periods.stream().anyMatch(period -> period.end() == null);
    }

    /** Nothing raises an alert during a suspension, and what happened during one raises none afterwards. */
    public boolean silence(Instant happenedAt) {
        return active() || periods.stream().anyMatch(period ->
                !happenedAt.isBefore(period.start()) && happenedAt.isBefore(period.end()));
    }

    /** What was recorded after recording stopped stays out for good, even if it arrives after the suspension. */
    public boolean discard(Instant recordedAt, Instant now) {
        return periods.stream().anyMatch(period -> {
            var stop = period.start().plus(RECORDING_CONTINUES);
            return period.end() == null ? !now.isBefore(stop) : !recordedAt.isBefore(stop) && recordedAt.isBefore(period.end());
        });
    }

    public Optional<Instant> lastEnd() {
        return periods.stream().map(Period::end).filter(Objects::nonNull).max(Instant::compareTo);
    }
}
