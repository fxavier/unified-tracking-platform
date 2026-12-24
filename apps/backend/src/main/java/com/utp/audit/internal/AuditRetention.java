package com.utp.audit.internal;

import java.time.Instant;

import com.utp.audit.ExpiringData;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Audit records last 2 years, whatever the organization has chosen. The database enforces it. */
@Component
class AuditRetention implements ExpiringData {

    private final JdbcClient jdbc;

    AuditRetention(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public String name() {
        return "audit_event";
    }

    @Override
    public int deleteBatch(Instant expired, Instant now) {
        return jdbc.sql("SELECT delete_expired_audit_events(?)").param(BATCH).query(Integer.class).single();
    }
}
