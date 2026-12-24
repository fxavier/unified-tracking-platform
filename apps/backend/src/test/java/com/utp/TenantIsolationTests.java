package com.utp;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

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
