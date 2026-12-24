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

    /** What isolate_tenant (migration V2) creates, as PostgreSQL prints it. */
    private static final String ONLY_THIS_ORGANIZATION =
            "(organization_id = (NULLIF(current_setting('app.tenant_id'::text, true), ''::text))::uuid)";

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
            assertThat(unprotectedTenantTables()).as("it has no policy").containsExactly("unprotected_probe");
            owner.sql("SELECT isolate_tenant('unprotected_probe')").query((row, number) -> 0).list();
            assertThat(unprotectedTenantTables()).isEmpty();
            // The database allows whatever any one policy allows.
            for (var policy : List.of("USING (true)", "FOR SELECT USING (true)", "FOR INSERT WITH CHECK (true)")) {
                owner.sql("CREATE POLICY open ON unprotected_probe " + policy).update();
                assertThat(unprotectedTenantTables()).as(policy).containsExactly("unprotected_probe");
                owner.sql("DROP POLICY open ON unprotected_probe").update();
            }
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
                          AND (NOT (c.relrowsecurity AND c.relforcerowsecurity)
                              OR NOT EXISTS (SELECT 1 FROM pg_policies p WHERE p.schemaname = 'public' AND p.tablename = c.relname)
                              OR EXISTS (SELECT 1 FROM pg_policies p WHERE p.schemaname = 'public' AND p.tablename = c.relname
                                  AND (p.qual IS DISTINCT FROM :expected OR p.with_check IS DISTINCT FROM :expected)))
                          AND c.relname <> 'source_directory'
                        ORDER BY c.relname
                        """)
                .param("expected", ONLY_THIS_ORGANIZATION)
                .query(String.class).list();
    }
}
