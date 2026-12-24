package com.utp.spike;

import static org.assertj.core.api.Assertions.assertThat;

import com.utp.spike.geofencing.GeofenceView;
import com.utp.spike.geofencing.Geofences;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import org.testcontainers.utility.DockerImageName;

// Context start-up already proves that Flyway migrates and Hibernate validates the geography column.
@SpringBootTest
@Testcontainers
class GeofencePersistenceTests {

    private static final double LATITUDE = -25.96;
    private static final double LONGITUDE = 32.58;

    @Container
    @ServiceConnection
    static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer(
            DockerImageName.parse(System.getProperty("postgis.image", "postgis/postgis:18-3.6"))
                    .asCompatibleSubstituteFor("postgres"));

    @Autowired
    Geofences geofences;

    @Autowired
    JdbcClient jdbc;

    @Test
    void storesLongitudeAndLatitudeInAGeographyColumn() {
        var saved = geofences.createCircle("stored", LATITUDE, LONGITUDE, 200);

        var row = jdbc.sql("""
                        SELECT ST_Y(center::geometry) AS latitude, ST_X(center::geometry) AS longitude,
                               ST_SRID(center::geometry) AS srid
                        FROM geofence WHERE id = :id
                        """)
                .param("id", saved.id())
                .query()
                .singleRow();

        assertThat(row).containsEntry("latitude", LATITUDE)
                .containsEntry("longitude", LONGITUDE)
                .containsEntry("srid", 4326);
    }

    @Test
    void measuresTheRadiusInMetersAndMapsTheResult() {
        var saved = geofences.createCircle("radius", LATITUDE, LONGITUDE, 200);

        // 0.001 degrees of longitude is about 100 m at this latitude; 0.003 is about 300 m.
        assertThat(geofences.findContaining(LATITUDE, LONGITUDE + 0.001))
                .contains(new GeofenceView(saved.id(), "radius", LATITUDE, LONGITUDE, 200));
        assertThat(geofences.findContaining(LATITUDE, LONGITUDE + 0.003))
                .extracting(GeofenceView::id)
                .doesNotContain(saved.id());
    }

    @Test
    void reportsDatabaseVersions() {
        var postgres = jdbc.sql("SHOW server_version").query(String.class).single();
        var postgis = jdbc.sql("SELECT postgis_lib_version()").query(String.class).single();
        System.out.println("UTP-SPIKE database: PostgreSQL " + postgres + ", PostGIS " + postgis);

        assertThat(postgres).startsWith("18.");
    }
}
