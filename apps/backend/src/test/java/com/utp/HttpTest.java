package com.utp;

import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureRestTestClient;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;
import org.testcontainers.utility.MountableFile;

/** Runs the whole backend over HTTP against a real database, connected as the restricted application role. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureRestTestClient
abstract class HttpTest {

    // Started once and shared by every test class; Testcontainers removes it when the JVM exits.
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse(System.getProperty("postgis.image", "postgis/postgis:18-3.6"))
                    .asCompatibleSubstituteFor("postgres"))
            .withDatabaseName("utp")
            .withUsername("utp_owner")
            .withPassword("utp_owner")
            .withCopyFileToContainer(
                    MountableFile.forHostPath("../../infrastructure/docker/postgres/00-roles.sql"),
                    "/docker-entrypoint-initdb.d/00-roles.sql");

    static {
        POSTGRES.start();
    }

    @DynamicPropertySource
    static void database(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.password", () -> "utp_app");
        registry.add("spring.flyway.password", POSTGRES::getPassword);
    }
}
