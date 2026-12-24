package com.utp.reporting.internal;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.utp.audit.Purpose;
import com.utp.organization.Tenant;
import com.utp.tracking.HistoryRequests;
import com.utp.tracking.PositionHistory;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/v1")
class ReportController {

    enum Kind {
        TRIPS, HISTORY
    }

    record NewExport(@NotNull UUID entityId, @NotNull Kind kind, @NotNull Instant from, @NotNull Instant to,
            @NotNull Purpose purpose) {
    }

    private static final Duration LONGEST_REPORT = Duration.ofDays(31);

    private final HistoryRequests requests;
    private final PositionHistory history;
    private final ExportService exports;
    private final TripRules rules;
    private final Clock clock;

    ReportController(HistoryRequests requests, PositionHistory history, ExportService exports, TripRules rules, Clock clock) {
        this.requests = requests;
        this.history = history;
        this.exports = exports;
        this.rules = rules;
        this.clock = clock;
    }

    @GetMapping("/reports/trips")
    @PreAuthorize("hasAuthority('reports:read')")
    List<Trip> trips(@RequestParam UUID entityId, @RequestParam Instant from, @RequestParam Instant to,
            @RequestParam Purpose purpose) {
        requests.authorize("TRIPS_VIEWED", entityId, from, to, purpose, LONGEST_REPORT);
        return trips(entityId, from, to);
    }

    @PostMapping("/exports")
    @PreAuthorize("hasAuthority('reports:export')")
    @ResponseStatus(HttpStatus.CREATED)
    @Transactional
    public ExportService.Link export(@Valid @RequestBody NewExport request) {
        var entityId = request.entityId();
        var from = request.from();
        var to = request.to();
        if (request.kind() == Kind.TRIPS) {
            requests.authorize("TRIPS_EXPORTED", entityId, from, to, request.purpose(), LONGEST_REPORT);
            return exports.save(entityId, from, to, "viagens.csv", exports.trips(trips(entityId, from, to)));
        }
        requests.authorize("HISTORY_EXPORTED", entityId, from, to, request.purpose(), HistoryRequests.LONGEST_HISTORY);
        return exports.save(entityId, from, to, "historico.csv", exports.positions(history.between(entityId, from, to)));
    }

    /** Needs no sign-in: whoever holds the link may use it, which is why it is unguessable and lasts 15 minutes. */
    @GetMapping("/downloads/{organizationId}/{token}")
    @PreAuthorize("permitAll()")
    ResponseEntity<byte[]> download(@PathVariable UUID organizationId, @PathVariable String token) {
        var file = Tenant.callAs(organizationId, () -> exports.open(token))
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND));
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(file.name()).build().toString())
                .body(file.content());
    }

    private List<Trip> trips(UUID entityId, Instant from, Instant to) {
        var now = clock.instant();
        return Trip.in(history.between(entityId, from, to), to.isBefore(now) ? to : now, rules);
    }
}
