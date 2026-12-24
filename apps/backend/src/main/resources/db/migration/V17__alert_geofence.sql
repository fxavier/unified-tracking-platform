-- As specification §6 defines it. Until now only the crossing connected an alert to its geofence.
ALTER TABLE alert ADD FOREIGN KEY (organization_id, geofence_id) REFERENCES geofence (organization_id, id) ON DELETE CASCADE;
