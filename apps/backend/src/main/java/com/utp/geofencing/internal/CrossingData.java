package com.utp.geofencing.internal;

import java.sql.Timestamp;

import com.utp.audit.EntityDataHolder;
import com.utp.audit.Erasure;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

@Component
class CrossingData implements EntityDataHolder {

    private final JdbcClient jdbc;

    CrossingData(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Their alerts go with them. */
    @Override
    public void erase(Erasure erasure) {
        var from = Timestamp.from(erasure.from());
        var to = Timestamp.from(erasure.to());
        jdbc.sql("DELETE FROM crossing WHERE entity_id = ? AND occurred_at >= ? AND occurred_at < ?")
                .params(erasure.entityId(), from, to).update();
        // Whether the entity is inside says where it was when last seen.
        jdbc.sql("""
                        UPDATE geofence_entity SET inside = NULL, pending_since = NULL, evaluated_at = NULL
                        WHERE entity_id = ? AND evaluated_at >= ? AND evaluated_at < ?
                        """)
                .params(erasure.entityId(), from, to).update();
    }
}
