package com.utp.organization;

import java.time.ZoneId;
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
        for (var id : jdbc.sql("SELECT id FROM organization").query(UUID.class).list()) {
            try {
                Tenant.runAs(id, () -> transaction.executeWithoutResult(status -> work.run()));
            } catch (RuntimeException e) {
                log.error("Scheduled work failed for organization {}", id, e);
            }
        }
    }

    /** The time zone of the current organization. */
    public ZoneId timeZone() {
        return ZoneId.of(jdbc.sql("SELECT time_zone FROM organization WHERE id = ?").param(Tenant.id()).query(String.class).single());
    }
}
