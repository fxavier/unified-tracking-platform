package com.utp.organization.internal;

import java.util.UUID;

record OrganizationView(UUID id, String name, String timeZone, int retentionDays, String status) {
}
