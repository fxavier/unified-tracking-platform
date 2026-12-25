package com.utp.reporting.internal;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.utp.audit.Purpose;
import com.utp.fleet.EntitySettings;
import com.utp.organization.CurrentMember;
import com.utp.organization.Organizations;
import com.utp.organization.Tenant;
import com.utp.tracking.HistoryRequests;
import com.utp.tracking.PositionHistory;
import com.utp.tracking.TrackingLocks;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class ReportController {

    enum Kind {
        TRIPS("TRIPS_EXPORTED", "viagens.csv", LONGEST_REPORT),
        HISTORY("HISTORY_EXPORTED", "historico.csv", HistoryRequests.LONGEST_HISTORY);

        private final String action;
        private final String fileName;
        private final Duration longest;

        Kind(String action, String fileName, Duration longest) {
            this.action = action;
            this.fileName = fileName;
            this.longest = longest;
        }
    }

    /** @param entity its exact name or plate, because staff may not see the organization's list */
    record PrivacyExport(@NotBlank String entity, @NotNull Kind kind, @NotNull Instant from, @NotNull Instant to) {
    }

    record NewExport(@NotNull UUID entityId, @NotNull Kind kind, @NotNull Instant from, @NotNull Instant to,
            @NotNull Purpose purpose) {
    }

    private static final Duration LONGEST_REPORT = Duration.ofDays(31);

    /** Shown by the browser itself, outside the web app. */
    private static final String NOTHING = """
            <!DOCTYPE html>
            <html lang="pt">
            <head><meta charset="utf-8"><meta name="viewport" content="width=device-width"><title>UTP</title></head>
            <body>
            <h1>Esta ligação não funciona</h1>
            <p>As ligações para descarregar ficheiros funcionam por pouco tempo. Se ainda precisar dos dados, faça uma nova \
            exportação no UTP ou contacte um administrador da sua organização.</p>
            </body>
            </html>
            """;

    private final HistoryRequests requests;
    private final PositionHistory history;
    private final ExportService exports;
    private final TripRules rules;
    private final Organizations organizations;
    private final EntitySettings entities;
    private final ExportEmail email;
    private final TrackingLocks locks;
    private final TransactionTemplate transaction;
    private final Clock clock;

    ReportController(HistoryRequests requests, PositionHistory history, ExportService exports, TripRules rules,
            Organizations organizations, EntitySettings entities, ExportEmail email, TrackingLocks locks, TransactionTemplate transaction, Clock clock) {
        this.organizations = organizations;
        this.entities = entities;
        this.email = email;
        this.locks = locks;
        this.transaction = transaction;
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
        var kind = request.kind();
        requests.authorize(kind.action, request.entityId(), request.from(), request.to(), request.purpose(), kind.longest);
        return exports.save(CurrentMember.get().userId(), request.entityId(), request.from(), request.to(), kind.fileName,
                content(kind, request.entityId(), request.from(), request.to()));
    }

    /**
     * A privacy request must not wait until a suspended organization pays. UTP's staff can start the export, but the
     * links go only to the organization's administrators, one to each.
     */
    @PostMapping("/platform/organizations/{organizationId}/exports")
    @PreAuthorize("hasRole('PLATFORM_ADMIN')")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void exportForSuspended(@PathVariable UUID organizationId, @Valid @RequestBody PrivacyExport request,
            @AuthenticationPrincipal Jwt jwt) {
        var kind = request.kind();
        organizations.callInSuspended(organizationId, () -> transaction.execute(status -> {
            var entityId = entities.find(request.entity());
            requests.record(UUID.fromString(jwt.getSubject()), kind.action, entityId, request.from(), request.to(),
                    Purpose.PRIVACY_REQUEST, kind.longest);
            var csv = content(kind, entityId, request.from(), request.to());
            // If one cannot be sent, nothing is kept or recorded, and links sent before it open nothing.
            for (var person : email.recipients()) {
                var link = exports.saveForAdministrator(person.id(), entityId, request.from(), request.to(), kind.fileName, csv);
                email.send(person, entities.name(entityId), request.from(), request.to(), link);
            }
            return true;
        }));
    }

    private String content(Kind kind, UUID entityId, Instant from, Instant to) {
        // An erasure either sees this file or has already taken what would be in it.
        locks.entity(entityId);
        // Deleting it takes the same lock, so it may be gone by now.
        entities.requireExisting(entityId);
        return kind == Kind.TRIPS ? exports.trips(trips(entityId, from, to)) : exports.positions(history.between(entityId, from, to));
    }

    /** Needs no sign-in: whoever holds the link may use it while it works, which is why it is unguessable and lasts briefly. */
    @GetMapping("/downloads/{organizationId}/{token}")
    @PreAuthorize("permitAll()")
    ResponseEntity<byte[]> download(@PathVariable String organizationId, @PathVariable String token) {
        return open(organizationId, token).map(ReportController::attachment)
                // The same whatever the reason, because anyone may hold a link.
                .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND).cacheControl(CacheControl.noStore())
                        .contentType(new MediaType("text", "html", StandardCharsets.UTF_8))
                        .body(NOTHING.getBytes(StandardCharsets.UTF_8)));
    }

    private Optional<ExportService.File> open(String organizationId, String token) {
        UUID id;
        try {
            id = UUID.fromString(organizationId);
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        return Tenant.callAs(id, () -> exports.open(token));
    }

    private static ResponseEntity<byte[]> attachment(ExportService.File file) {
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
