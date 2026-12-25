package com.utp.audit;

import java.time.Instant;
import java.util.UUID;

import tools.jackson.databind.JsonNode;

/**
 * How something was after a change that removed data or withdrew access.
 *
 * @param subject what it is about. Of several about the same one, only the last still counts
 * @param state null when the subject was gone
 */
public record Removal(UUID id, UUID organizationId, String kind, UUID subject, JsonNode state, Instant recordedAt) {
}
