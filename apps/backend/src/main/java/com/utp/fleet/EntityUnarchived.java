package com.utp.fleet;

import java.util.UUID;

/**
 * An archived entity is in use again, without a tracker. Handled in the same transaction: where it was and what was going
 * on with it when its last tracker reported says nothing about now. Take the lock of {@code TrackingLocks} first.
 */
public record EntityUnarchived(UUID entityId) {
}
