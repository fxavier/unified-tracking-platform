package com.utp.audit;

import java.sql.Timestamp;
import java.time.Instant;

import org.springframework.jdbc.core.simple.JdbcClient;

/** Something that a module keeps for a limited time only (ADR-013). Each module declares its own as beans. */
public interface ExpiringData {

    int BATCH = 5000;

    /** What the record of a run calls it. */
    String name();

    /**
     * Deletes up to {@link #BATCH} rows of the current organization.
     *
     * @param expired the end of the organization's retention period: what is older has to go
     * @return how many; fewer than a full batch when nothing is left
     */
    int deleteBatch(Instant expired, Instant now);

    /** @param condition may use the columns of the table, {@code :expired} and {@code :now} */
    static ExpiringData rows(JdbcClient jdbc, String table, String condition) {
        return new ExpiringData() {
            @Override
            public String name() {
                return table;
            }

            @Override
            public int deleteBatch(Instant expired, Instant now) {
                return jdbc.sql("DELETE FROM %1$s WHERE ctid = ANY (ARRAY(SELECT ctid FROM %1$s WHERE %2$s LIMIT %3$d))"
                                .formatted(table, condition, BATCH))
                        .param("expired", Timestamp.from(expired)).param("now", Timestamp.from(now)).update();
            }
        };
    }
}
