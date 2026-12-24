package com.utp.organization;

import java.time.ZoneId;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/** What other modules need to know about organizations. */
@Component
@Transactional(readOnly = true)
public class Organizations {

    public record Recipient(UUID userId, boolean allEntities) {
    }

    private static final Logger log = LoggerFactory.getLogger(Organizations.class);

    private final JdbcClient jdbc;
    private final TransactionTemplate transaction;

    Organizations(JdbcClient jdbc, TransactionTemplate transaction) {
        this.jdbc = jdbc;
        this.transaction = transaction;
    }

    /** Does scheduled work for every organization, each in its own transaction so that one failure stops no other. */
    @Transactional(propagation = Propagation.NEVER)
    public void forEach(Runnable work) {
        forEachOutsideTransaction(() -> transaction.executeWithoutResult(status -> work.run()));
    }

    /** For work that waits for other systems and must not hold a database connection meanwhile. */
    @Transactional(propagation = Propagation.NEVER)
    public void forEachOutsideTransaction(Runnable work) {
        for (var id : jdbc.sql("SELECT id FROM organization").query(UUID.class).list()) {
            try {
                Tenant.runAs(id, work);
            } catch (RuntimeException e) {
                log.error("Scheduled work failed for organization {}", id, e);
            }
        }
    }

    /** Members of the current organization who want an email about alerts and whose role may read them. */
    public List<Recipient> alertEmailRecipients() {
        return jdbc.sql("SELECT user_id, role, all_entities, alert_emails FROM member")
                .query((row, number) -> Role.valueOf(row.getString("role")).wantsAlertEmails(row.getObject("alert_emails", Boolean.class))
                        ? Optional.of(new Recipient(row.getObject("user_id", UUID.class), row.getBoolean("all_entities")))
                        : Optional.<Recipient>empty())
                .list().stream().flatMap(Optional::stream).toList();
    }

    /** The time zone of the current organization. */
    public ZoneId timeZone() {
        return ZoneId.of(jdbc.sql("SELECT time_zone FROM organization WHERE id = ?").param(Tenant.id()).query(String.class).single());
    }
}
