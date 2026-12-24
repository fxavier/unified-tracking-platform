CREATE EXTENSION IF NOT EXISTS postgis;

CREATE TABLE geofence (
    id            UUID PRIMARY KEY,
    name          VARCHAR(120) NOT NULL,
    center        GEOGRAPHY(Point, 4326) NOT NULL,
    radius_meters REAL NOT NULL CHECK (radius_meters BETWEEN 50 AND 100000)
);
