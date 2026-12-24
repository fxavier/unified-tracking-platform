package com.utp;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

/**
 * The tests' owner is a superuser and so passes row-level security. The real one does not, and a migration that changes
 * rows of a tenant table would silently find none.
 */
class RevokedAtMigrationTests {

    @Test
    void theTimeOfAnEarlierRevocationIsCopiedByAnOwnerUnderRowLevelSecurity() {
        var superuser = client(HttpTest.POSTGRES.getJdbcUrl(), HttpTest.POSTGRES.getUsername(), HttpTest.POSTGRES.getPassword());
        superuser.sql("CREATE ROLE utp_migrator LOGIN PASSWORD 'utp_migrator' NOSUPERUSER NOBYPASSRLS").update();
        superuser.sql("CREATE DATABASE migration OWNER utp_migrator").update();
        var url = HttpTest.POSTGRES.getJdbcUrl().replace("/utp", "/migration");
        var database = client(url, HttpTest.POSTGRES.getUsername(), HttpTest.POSTGRES.getPassword());
        database.sql("CREATE EXTENSION postgis").update();
        database.sql("CREATE EXTENSION btree_gist").update();
        var flyway = Flyway.configure().dataSource(url, "utp_migrator", "utp_migrator");
        flyway.target("17").load().migrate();

        var organization = UUID.randomUUID();
        database.sql("INSERT INTO organization (id, name) VALUES (?, 'x')").param(organization).update();
        for (var status : new String[] {"REVOKED", "ACTIVE"}) {
            var source = UUID.randomUUID();
            database.sql("INSERT INTO tracking_source (id, organization_id, external_id, status, created_at) VALUES (?, ?, ?, ?, now())")
                    .params(source, organization, status, status).update();
            database.sql("""
                            INSERT INTO source_directory (provider, external_id, organization_id, source_id, revoked_at)
                            VALUES ('traccar', ?, ?, ?, CASE WHEN ? = 'REVOKED' THEN TIMESTAMPTZ '2026-01-02T03:04:05Z' END)
                            """)
                    .params(status, organization, source, status).update();
        }
        flyway.target("latest").load().migrate();

        assertThat(database.sql("""
                        SELECT external_id FROM tracking_source WHERE revoked_at = TIMESTAMPTZ '2026-01-02T03:04:05Z'
                        """).query(String.class).list()).containsExactly("REVOKED");
        assertThat(database.sql("SELECT count(*) FROM tracking_source WHERE revoked_at IS NULL").query(Long.class).single()).isOne();
        assertThat(database.sql("SELECT relforcerowsecurity FROM pg_class WHERE relname = 'tracking_source'")
                .query(Boolean.class).single()).isTrue();
    }

    private static JdbcClient client(String url, String user, String password) {
        return JdbcClient.create(new DriverManagerDataSource(url, user, password));
    }
}
