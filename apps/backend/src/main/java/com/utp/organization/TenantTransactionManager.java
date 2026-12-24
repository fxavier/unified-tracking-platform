package com.utp.organization;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.jpa.JpaTransactionManager;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionDefinition;

/** Tells the database which organization each transaction belongs to, so row-level security can apply (ADR-012). */
@Component("transactionManager")
class TenantTransactionManager extends JpaTransactionManager {

    @Override
    protected void doBegin(Object transaction, TransactionDefinition definition) {
        super.doBegin(transaction, definition);
        try {
            // The third argument limits the setting to this transaction, so it cannot leak through the pool.
            Tenant.current().ifPresent(id -> new JdbcTemplate(getDataSource())
                    .queryForObject("SELECT set_config('app.tenant_id', ?, true)", String.class, id.toString()));
        } catch (RuntimeException | Error e) {
            doCleanupAfterCompletion(transaction);
            throw e;
        }
    }
}
