package com.utp.geofencing.internal;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Stream;

import com.utp.audit.Audit;
import com.utp.audit.Removal;
import com.utp.audit.Removals;
import com.utp.audit.RepeatableRemoval;
import com.utp.fleet.EntityAccess;
import com.utp.geofencing.ActiveHours;
import com.utp.geofencing.Crossings;
import com.utp.organization.CurrentMember;
import com.utp.organization.NotFoundException;
import com.utp.organization.Tenant;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@Service
@Transactional
class GeofenceService implements RepeatableRemoval {

    private static final String KIND = "GEOFENCE";

    record GeofenceView(UUID id, String name, GeofenceDetails.Circle circle, List<GeofenceDetails.Point> polygon,
            boolean active, Set<UUID> entityIds, boolean alertOnEntry, boolean alertOnExit, ActiveHours activeHours) {
    }

    /** The shape as PostGIS reads it. Exactly one of them is present. */
    private record Shape(String center, Float radius, String area) {
    }

    private final JdbcClient jdbc;
    private final EntityAccess access;
    private final Audit audit;
    private final JsonMapper json;
    private final Removals removals;

    GeofenceService(JdbcClient jdbc, EntityAccess access, Audit audit, JsonMapper json, Removals removals) {
        this.removals = removals;
        this.jdbc = jdbc;
        this.access = access;
        this.audit = audit;
        this.json = json;
    }

    /** Every geofence, but only the links to entities the member can see. */
    @Transactional(readOnly = true)
    public List<GeofenceView> all() {
        return jdbc.sql("""
                        SELECT id, name, active, alert_on_entry, alert_on_exit, active_days, active_from, active_to, radius_meters, ST_Y(center::geometry) AS latitude, ST_X(center::geometry) AS longitude,
                               ST_AsGeoJSON(area, 9) AS area,
                               ARRAY(SELECT entity_id FROM geofence_entity WHERE geofence_id = id AND entity_id = ANY(?)) AS entity_ids
                        FROM geofence ORDER BY name, id
                        """)
                .param(access.visible().toArray(UUID[]::new))
                .query((row, number) -> {
                    var area = row.getString("area");
                    return new GeofenceView(row.getObject("id", UUID.class), row.getString("name"),
                            area != null ? null : new GeofenceDetails.Circle(
                                    new GeofenceDetails.Point(row.getDouble("latitude"), row.getDouble("longitude")),
                                    row.getFloat("radius_meters")),
                            area == null ? null : points(area), row.getBoolean("active"),
                            Set.of((UUID[]) row.getArray("entity_ids").getArray()), row.getBoolean("alert_on_entry"),
                            row.getBoolean("alert_on_exit"), Crossings.activeHours(row));
                }).list();
    }

    public UUID create(GeofenceDetails details) {
        var id = UUID.randomUUID();
        var shape = shapeOf(details);
        jdbc.sql("""
                        INSERT INTO geofence (id, organization_id, name, active, center, radius_meters, area)
                        VALUES (:id, :organization, :name, :active, ST_GeomFromGeoJSON(CAST(:center AS text))::geography, :radius,
                                ST_GeomFromGeoJSON(CAST(:area AS text))::geography)
                        """)
                .param("id", id).param("organization", Tenant.id()).param("name", details.name().strip()).param("active", details.active())
                .param("center", shape.center()).param("radius", shape.radius()).param("area", shape.area()).update();
        setAlerts(id, details);
        link(id, details.entityIds());
        record("GEOFENCE_CREATED", id);
        return id;
    }

    public void update(UUID id, GeofenceDetails details) {
        lock(id);
        var before = withoutLinks(id);
        var shape = shapeOf(details);
        // Where an entity stood relative to the old shape, or before a pause, says nothing about a crossing now.
        jdbc.sql("""
                        UPDATE geofence_entity SET inside = NULL, pending_since = NULL
                        WHERE geofence_id = :id AND NOT EXISTS (
                            SELECT 1 FROM geofence g WHERE g.id = :id AND g.active = :active
                                AND g.radius_meters IS NOT DISTINCT FROM CAST(:radius AS real)
                                AND ST_AsBinary(g.center) IS NOT DISTINCT FROM ST_AsBinary(ST_GeomFromGeoJSON(CAST(:center AS text)))
                                AND ST_AsBinary(g.area) IS NOT DISTINCT FROM ST_AsBinary(ST_GeomFromGeoJSON(CAST(:area AS text))))
                        """)
                .param("id", id).param("active", details.active())
                .param("center", shape.center()).param("radius", shape.radius()).param("area", shape.area()).update();
        jdbc.sql("""
                        UPDATE geofence SET name = :name, active = :active, radius_meters = :radius,
                            center = ST_GeomFromGeoJSON(CAST(:center AS text))::geography,
                            area = ST_GeomFromGeoJSON(CAST(:area AS text))::geography
                        WHERE id = :id
                        """)
                .param("id", id).param("name", details.name().strip()).param("active", details.active())
                .param("center", shape.center()).param("radius", shape.radius()).param("area", shape.area()).update();
        setAlerts(id, details);
        if (!before.equals(withoutLinks(id))) {
            requireNoneHidden("geofence_entity", id);
        }
        link(id, details.entityIds());
        record("GEOFENCE_UPDATED", id);
    }

    public void delete(UUID id) {
        lock(id);
        requireNoneHidden("geofence_entity", id);
        // These go with the geofence.
        requireNoneHidden("crossing", id);
        remove(id);
        removals.record(Tenant.id(), KIND, id, null);
        record("GEOFENCE_DELETED", id);
    }

    private boolean remove(UUID id) {
        return jdbc.sql("DELETE FROM geofence WHERE id = ?").param(id).update() == 1;
    }

    @Override
    public String kind() {
        return KIND;
    }

    @Override
    public boolean repeat(Removal removal) {
        return remove(removal.subject());
    }

    /** Takes the same locks in the same order as {@link CrossingDetector}, so that the two never wait for each other. */
    private void lock(UUID id) {
        jdbc.sql("SELECT entity_id FROM geofence_entity WHERE geofence_id = ? ORDER BY entity_id FOR UPDATE").param(id)
                .query(UUID.class).list();
        if (jdbc.sql("SELECT id FROM geofence WHERE id = ? FOR UPDATE").param(id).query(UUID.class).optional().isEmpty()) {
            throw new NotFoundException(id);
        }
    }

    private GeofenceView withoutLinks(UUID id) {
        var g = all().stream().filter(geofence -> geofence.id().equals(id)).findFirst().orElseThrow();
        return new GeofenceView(g.id(), g.name(), g.circle(), g.polygon(), g.active(), Set.of(), g.alertOnEntry(), g.alertOnExit(), g.activeHours());
    }

    /** What a member changes must not affect entities that they cannot see. */
    private void requireNoneHidden(String table, UUID id) {
        if (jdbc.sql("SELECT EXISTS (SELECT 1 FROM " + table + " WHERE geofence_id = ? AND entity_id <> ALL(?))")
                .params(id, access.visible().toArray(UUID[]::new)).query(Boolean.class).single()) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN, "This geofence also concerns entities you cannot see");
        }
    }

    private void setAlerts(UUID id, GeofenceDetails details) {
        var hours = details.activeHours();
        jdbc.sql("""
                        UPDATE geofence SET alert_on_entry = :entry, alert_on_exit = :exit, active_days = CAST(:days AS smallint[]),
                            active_from = CAST(:from AS time), active_to = CAST(:to AS time)
                        WHERE id = :id
                        """)
                .param("id", id).param("entry", details.alertOnEntry()).param("exit", details.alertOnExit())
                .param("days", hours == null ? null : hours.days().stream().map(day -> (short) day.getValue()).toArray(Short[]::new))
                .param("from", hours == null ? null : hours.from().toString()).param("to", hours == null ? null : hours.to().toString())
                .update();
    }

    /** Leaves links to entities the member cannot see as they are. */
    private void link(UUID id, Set<UUID> entityIds) {
        entityIds.forEach(access::requireVisible);
        var unlinked = new HashSet<>(access.visible());
        unlinked.removeAll(entityIds);
        jdbc.sql("DELETE FROM geofence_entity WHERE geofence_id = ? AND entity_id = ANY(?)")
                .params(id, unlinked.toArray(UUID[]::new)).update();
        jdbc.sql("""
                        INSERT INTO geofence_entity (organization_id, geofence_id, entity_id)
                        SELECT ?, ?, unnest(CAST(? AS uuid[])) ON CONFLICT DO NOTHING
                        """)
                .params(Tenant.id(), id, entityIds.toArray(UUID[]::new)).update();
    }

    private Shape shapeOf(GeofenceDetails details) {
        if (details.circle() != null) {
            return new Shape(json.writeValueAsString(Map.of("type", "Point", "coordinates",
                    coordinates(details.circle().center()))), details.circle().radiusMeters(), null);
        }
        var ring = new ArrayList<>(details.polygon().stream().map(GeofenceService::coordinates).toList());
        ring.add(ring.getFirst());
        var area = json.writeValueAsString(Map.of("type", "Polygon", "coordinates", List.of(ring)));
        if (!jdbc.sql("SELECT ST_IsValid(g) AND ST_Area(g) > 0 FROM ST_GeomFromGeoJSON(?) g").param(area).query(Boolean.class).single()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "The sides of the polygon must not cross each other");
        }
        return new Shape(null, null, area);
    }

    /** Rounded to what {@link #all} returns, so that a shape saved as it was shown is the same shape. */
    private static List<Double> coordinates(GeofenceDetails.Point point) {
        return List.of(rounded(point.longitude()), rounded(point.latitude()));
    }

    private static double rounded(double degrees) {
        return Math.round(degrees * 1e9) / 1e9;
    }

    private List<GeofenceDetails.Point> points(String area) {
        var ring = json.readTree(area).get("coordinates").get(0);
        return Stream.iterate(0, i -> i + 1).limit(ring.size() - 1)
                .map(i -> new GeofenceDetails.Point(ring.get(i).get(1).asDouble(), ring.get(i).get(0).asDouble())).toList();
    }

    private void record(String action, UUID id) {
        audit.record(Tenant.id(), CurrentMember.get().userId(), action, id);
    }
}
