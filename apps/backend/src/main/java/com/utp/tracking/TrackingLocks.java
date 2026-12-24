package com.utp.tracking;

import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Lets one transaction at a time work on a source or an entity. Row locks would not cover the very first position. To
 * avoid deadlocks, lock sources before entities, and several of a kind in their natural order.
 */
@Component
public class TrackingLocks {

    private final JdbcClient jdbc;

    TrackingLocks(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void source(String externalId) {
        lock("source " + externalId);
    }

    public void entity(UUID entityId) {
        lock(entityId.toString());
    }

    private void lock(String key) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?, 0))").param(key).query((row, number) -> 0).single();
    }
}
