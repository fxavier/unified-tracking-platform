# Unified Tracking Platform

UTP lets organizations see where their vehicles and assets are and have been, and alerts them when something needs attention.

## Language

**Tracked entity**:
Something an organization wants to locate: a vehicle or an asset.
_Avoid_: Device, object, unit

**Vehicle**:
A tracked entity that is driven and has a licence plate.
_Avoid_: Car, truck

**Asset**:
A tracked entity that is not a vehicle, such as a generator, container or trailer.
_Avoid_: Device, equipment

**Source**:
Anything that reports positions to UTP. It is never itself the thing being located.
_Avoid_: Device, sensor

**Tracker**:
A source that is a physical GPS unit installed in or on a tracked entity.
_Avoid_: Device, GPS

**Assignment**:
The period during which a source reports for a particular tracked entity. At any moment a source has at most one tracked entity, and a tracked entity at most one source.
_Avoid_: Link, pairing, installation

**Trip**:
A continuous stretch of movement by a tracked entity, derived from its position history. It is a view of the past, not a record, so it can change when late positions arrive.
_Avoid_: Journey, route

**Geofence**:
A named area on the map, drawn as a circle or polygon, whose crossings matter to an organization.
_Avoid_: Zone, perimeter

**Crossing**:
The moment a tracked entity is confirmed to have entered or exited a geofence. It is recorded whether or not it raises an alert.
_Avoid_: Transition, breach

**Alert**:
A notice to an organization that a tracked entity needs attention. It is either a condition alert or an occurrence alert.
_Avoid_: Alarm, notification, warning

**Condition alert**:
An alert for something that stays true for a while: offline, overspeed, low battery or power disconnected. It resolves by itself when the condition ends.

**Occurrence alert**:
An alert for something that happens at an instant, namely a crossing. It has no end, so it is never resolved.

**Acknowledge**:
To state that a person has seen an alert. It does not end the condition or affect later alerts.
_Avoid_: Resolve, close, dismiss

**Active hours**:
The days and times during which a geofence's crossings raise alerts, in the organization's time zone. A geofence without active hours is always active.
_Avoid_: Schedule, curfew

**Organization**:
A customer of UTP. It owns its tracked entities, sources, geofences and alerts, and never sees another organization's.
_Avoid_: Tenant, company, client, account

**Member**:
A person who belongs to an organization and can use UTP on its behalf, for all of its tracked entities or only some. Only members receive alerts.
_Avoid_: User, recipient, contact

**Invitation**:
A request to a person to become a member of an organization. Until they accept it they are not a member, and the organization knows of them only what it typed. It can be refused or withdrawn, and expires after 7 days.
_Avoid_: Pending member, request

**Offline**:
The condition of a tracked entity whose source has been silent for longer than expected. It says nothing about the cause: no signal and a disabled tracker look the same. A source that reports without knowing where it is, is not silent.
_Avoid_: Disconnected, inactive, lost

**Power disconnected**:
The condition of a tracker that reports it has lost its external power and is running on its own battery.
_Avoid_: Tampering, unplugged, offline

**Erasure**:
The permanent removal of everything that shows where a tracked entity was during a given period. Data from an erased period is never accepted again.
_Avoid_: Deletion, anonymization, purge

**Retention**:
How long an organization keeps position history before it is deleted automatically.
_Avoid_: Archiving, expiry

**Suspension**:
A temporary state in which an organization's members lose access while its positions are still recorded for a limited time. It is reversible and loses no history if lifted within that time.
_Avoid_: Deactivation, cancellation, blocking

**Purpose**:
The reason a member gives for viewing or exporting position history: operations, incident, customer query, driver conduct, or legal or privacy request.
_Avoid_: Reason, justification, comment

**Platform administrator**:
A person who runs UTP itself and creates organizations. They are not a member of any organization and cannot see where its tracked entities are.
_Avoid_: Admin, superuser, support

**Support access**:
Temporary, read-only access to an organization's data, granted to a platform administrator by that organization.
_Avoid_: Impersonation, backdoor
