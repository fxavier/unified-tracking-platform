package com.utp;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import com.utp.organization.Tenant;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.support.TransactionTemplate;

class TenantIsolationTests extends HttpTest {

    @Autowired
    JdbcClient app;

    final JdbcClient owner = JdbcClient.create(new DriverManagerDataSource(
            POSTGRES.getJdbcUrl(), POSTGRES.getUsername(), POSTGRES.getPassword()));

    @Test
    void theApplicationCannotBypassRowLevelSecurity() {
        var role = app.sql("""
                        SELECT rolname, rolsuper OR rolbypassrls AS bypasses,
                               EXISTS (SELECT 1 FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
                                       WHERE n.nspname = 'public' AND c.relowner = r.oid) AS owns_tables
                        FROM pg_roles r WHERE rolname = current_user
                        """)
                .query().singleRow();

        assertThat(role).containsEntry("rolname", "utp_app")
                .containsEntry("bypasses", false)
                .containsEntry("owns_tables", false);
    }

    @Test
    void everyTenantTableForcesRowLevelSecurity() {
        assertThat(unprotectedTenantTables()).isEmpty();
    }

    // Reads as the application does, with no filter of its own, so only the database can hide the rows.
    @Test
    void rowsAreVisibleOnlyInsideTheirOwnOrganization(@Autowired TransactionTemplate transaction) {
        var mine = newOrganization();
        var other = newOrganization();
        Supplier<List<UUID>> visible = () -> transaction.execute(status -> app
                .sql("SELECT DISTINCT organization_id FROM member").query(UUID.class).list());

        assertThat(Tenant.callAs(mine.organizationId(), visible)).containsExactly(mine.organizationId());
        // The connection returns to the pool in between: the setting must not survive the transaction.
        assertThat(visible.get()).isEmpty();
        assertThatThrownBy(() -> Tenant.runAs(mine.organizationId(), () -> transaction.executeWithoutResult(status -> app
                .sql("INSERT INTO member (organization_id, user_id, role) VALUES (?, ?, 'ADMIN')")
                .params(other.organizationId(), UUID.randomUUID()).update())))
                .hasMessageContaining("row-level security");
    }

    // Without this, the check above would also pass if its query were wrong.
    @Test
    void theCheckDetectsAnUnprotectedTable() {
        owner.sql("CREATE TABLE unprotected_probe (organization_id UUID)").update();
        try {
            assertThat(unprotectedTenantTables()).containsExactly("unprotected_probe");
            owner.sql("ALTER TABLE unprotected_probe ENABLE ROW LEVEL SECURITY").update();
            assertThat(unprotectedTenantTables()).containsExactly("unprotected_probe");
            owner.sql("ALTER TABLE unprotected_probe FORCE ROW LEVEL SECURITY").update();
            assertThat(unprotectedTenantTables()).isEmpty();
        } finally {
            owner.sql("DROP TABLE unprotected_probe").update();
        }
    }

    // source_directory is read before the tenant is known, so it is the only exception (ADR-012).
    private List<String> unprotectedTenantTables() {
        return owner.sql("""
                        SELECT c.relname FROM pg_class c
                        JOIN pg_namespace n ON n.oid = c.relnamespace
                        JOIN pg_attribute a ON a.attrelid = c.oid AND a.attname = 'organization_id' AND NOT a.attisdropped
                        WHERE n.nspname = 'public' AND c.relkind IN ('r', 'p')
                          AND NOT (c.relrowsecurity AND c.relforcerowsecurity)
                          AND c.relname <> 'source_directory'
                        ORDER BY c.relname
                        """)
                .query(String.class).list();
    }
}
