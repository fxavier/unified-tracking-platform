package com.utp.audit;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import tools.jackson.databind.json.JsonMapper;

/**
 * The list of what was removed or withdrawn, which survives the loss of the database (ADR-0022). Every entry is a row,
 * stored together with the change itself, and then a file of its own in a directory outside the database.
 */
@Component
public class Removals {

    /** Backups go back 14 days. */
    private static final Duration KEPT = Duration.ofDays(21);

    private static final Logger log = LoggerFactory.getLogger(Removals.class);
    // The time comes first, so that the files sort by it.
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("uuuuMMdd'T'HHmmssSSSX").withZone(ZoneOffset.UTC);
    private static final Pattern NAME = Pattern.compile("([0-9TZ]+)_([0-9a-f-]{36})_([0-9a-f-]{36})\\.json");

    /** An entry in the directory, known by its name only. */
    public record Listed(Path file, Instant recordedAt, UUID organizationId, UUID id) {
    }

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Clock clock;
    private final Path directory;

    Removals(JdbcClient jdbc, JsonMapper json, Clock clock, @Value("${utp.removals-directory}") Path directory) {
        // Now, and not when the first change cannot be written.
        if (!Files.isDirectory(directory) || !Files.isWritable(directory)) {
            throw new IllegalStateException("UTP_REMOVALS_DIR must be a directory that UTP can write to: " + directory);
        }
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
        this.directory = directory;
    }

    /**
     * Call it in the transaction of the change, after the change and while its locks are held, so that the last entry about
     * a subject says how it really is. Identifiers and times only: never a name, an email address or coordinates.
     *
     * @param state null when the subject is gone
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void record(UUID organizationId, String kind, UUID subject, Object state) {
        var removal = new Removal(UUID.randomUUID(), organizationId, kind, subject, state == null ? null : json.valueToTree(state),
                clock.instant().truncatedTo(ChronoUnit.MICROS));
        add(removal);
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                try {
                    write(removal);
                } catch (RuntimeException e) {
                    // The change stands and its row is safe, so complete() writes the file later.
                    log.error("A removal was not written to the list and will be tried again", e);
                }
            }
        });
    }

    /** @return null when the subject was gone */
    public <T> T state(Removal removal, Class<T> type) {
        return removal.state() == null || removal.state().isNull() ? null : json.treeToValue(removal.state(), type);
    }

    /** What the directory holds, without what no backup can need any more. */
    public List<Listed> listed() {
        return files().stream().filter(entry -> !entry.recordedAt().isBefore(expiry())).toList();
    }

    /** Whether somebody has to say what happened: nothing at all is in the directory, not even a file that says to go on. */
    public boolean nothingListed() {
        try (var files = Files.list(directory)) {
            return files.allMatch(file -> file.equals(copied()) || file.toString().endsWith(".tmp"));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** @return those that the database does not know, of the current organization. There are none unless it was restored */
    @Transactional(readOnly = true)
    public List<Removal> unknown(List<Listed> entries) {
        var known = jdbc.sql("SELECT id FROM removal").query(UUID.class).set();
        return entries.stream().filter(entry -> !known.contains(entry.id())).map(entry -> read(entry.file())).toList();
    }

    @Transactional(readOnly = true)
    public boolean anyBefore(Instant moment) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM removal WHERE recorded_at < ? AND recorded_at >= ?)")
                .params(Timestamp.from(moment), Timestamp.from(expiry())).query(Boolean.class).single();
    }

    /** Whether the database knows of a later change to the same subject. */
    @Transactional(readOnly = true)
    public boolean superseded(Removal removal) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM removal WHERE kind = ? AND subject = ? AND recorded_at > ?)")
                .params(removal.kind(), removal.subject(), Timestamp.from(removal.recordedAt())).query(Boolean.class).single();
    }

    @Transactional
    public void add(Removal removal) {
        jdbc.sql("INSERT INTO removal (id, organization_id, kind, subject, state, recorded_at) VALUES (?, ?, ?, ?, ?::jsonb, ?)")
                .params(removal.id(), removal.organizationId(), removal.kind(), removal.subject(),
                        removal.state() == null ? null : json.writeValueAsString(removal.state()), Timestamp.from(removal.recordedAt()))
                .update();
    }

    /** Whether the current organization has an entry from before the moment that is not in the directory. */
    @Transactional(readOnly = true)
    public boolean anyUnlisted(List<Listed> entries, Instant before) {
        var listed = entries.stream().map(Listed::id).collect(Collectors.toSet());
        return !listed.containsAll(jdbc.sql("SELECT id FROM removal WHERE recorded_at >= ? AND recorded_at < ?")
                .params(Timestamp.from(expiry()), Timestamp.from(before)).query(UUID.class).set());
    }

    /** Whether the directory used to be copied away from the machine, but not since the moment. */
    public boolean copyStoppedBefore(Instant moment) {
        try {
            return Files.getLastModifiedTime(copied()).toInstant().isBefore(moment);
        } catch (NoSuchFileException e) {
            // Nothing says that it is copied, for example in development.
            return false;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** What copies the directory touches this file each time that it succeeds. */
    private Path copied() {
        return directory.resolve("copied");
    }

    /** Writes the files of the current organization that are missing, because UTP stopped or the disk was full. */
    @Transactional(readOnly = true)
    public void complete(List<Listed> entries) {
        var listed = entries.stream().map(Listed::id).collect(Collectors.toSet());
        jdbc.sql("SELECT id, organization_id, kind, subject, state::text, recorded_at FROM removal WHERE recorded_at >= ?")
                .param(Timestamp.from(expiry()))
                .query((row, number) -> new Removal(row.getObject("id", UUID.class), row.getObject("organization_id", UUID.class),
                        row.getString("kind"), row.getObject("subject", UUID.class),
                        row.getString("state") == null ? null : json.readTree(row.getString("state")), row.getTimestamp("recorded_at").toInstant()))
                .list().stream().filter(removal -> !listed.contains(removal.id())).forEach(this::write);
    }

    public void deleteExpiredFiles() {
        var oldest = TIME.format(expiry());
        // By name, which begins with the time, so that unfinished ones go too.
        try (var files = Files.newDirectoryStream(directory, "[0-9]*")) {
            for (var file : files) {
                if (file.getFileName().toString().compareTo(oldest) < 0) {
                    Files.deleteIfExists(file);
                }
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private Instant expiry() {
        return clock.instant().minus(KEPT);
    }

    private List<Listed> files() {
        try (var files = Files.list(directory)) {
            return files.map(file -> NAME.matcher(file.getFileName().toString())).filter(name -> name.matches())
                    .map(name -> new Listed(directory.resolve(name.group()), Instant.from(TIME.parse(name.group(1))),
                            UUID.fromString(name.group(2)), UUID.fromString(name.group(3)))).toList();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private Removal read(Path file) {
        try {
            return json.readValue(Files.readString(file), Removal.class);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    /** A file is there completely or not at all, also after a power failure. */
    private void write(Removal removal) {
        var name = TIME.format(removal.recordedAt()) + "_" + removal.organizationId() + "_" + removal.id() + ".json";
        // Its own, because the job and the request that made the change may write the same entry at once.
        var unfinished = directory.resolve(name + "." + UUID.randomUUID() + ".tmp");
        try {
            try {
                try (var file = FileChannel.open(unfinished, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, StandardOpenOption.WRITE)) {
                    var content = ByteBuffer.wrap(json.writeValueAsString(removal).getBytes(StandardCharsets.UTF_8));
                    while (content.hasRemaining()) {
                        file.write(content);
                    }
                    file.force(true);
                }
                Files.move(unfinished, directory.resolve(name), StandardCopyOption.ATOMIC_MOVE);
            } finally {
                // Gone already if all went well. On a full disk every retry would leave another one.
                Files.deleteIfExists(unfinished);
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Configuration
    static class Retention {

        /** Its file goes before its row, because a file without a row is the sign of a restored database. */
        @Bean
        ExpiringData expiredRemovals(JdbcClient jdbc, Removals removals) {
            var rows = ExpiringData.rows(jdbc, "removal", "recorded_at < CAST(:now AS timestamptz) - interval '%d days'".formatted(KEPT.toDays()));
            return new ExpiringData() {
                @Override
                public String name() {
                    return rows.name();
                }

                @Override
                public int deleteBatch(Instant expired, Instant now) {
                    removals.deleteExpiredFiles();
                    return rows.deleteBatch(expired, now);
                }
            };
        }
    }
}
