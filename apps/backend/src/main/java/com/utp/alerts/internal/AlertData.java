package com.utp.alerts.internal;

import java.sql.Timestamp;

import com.utp.audit.EntityDataHolder;
import com.utp.audit.Erasure;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class AlertData implements EntityDataHolder {

    private final JdbcClient jdbc;

    AlertData(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void erase(Erasure erasure) {
        jdbc.sql("""
                        DELETE FROM alert WHERE entity_id = :entity
                            AND (occurred_at >= :from AND occurred_at < :to OR ended_at >= :from AND ended_at < :to)
                        """)
                .param("entity", erasure.entityId()).param("from", Timestamp.from(erasure.from()))
                .param("to", Timestamp.from(erasure.to())).update();
    }
}
