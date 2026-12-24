package com.utp.reporting.internal;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * FR-007. To be calibrated with real trackers.
 *
 * @param speedKmh moving means faster than this
 * @param start how long an entity must move before it counts as a trip
 * @param stop how long it must stand still before the trip has ended
 */
@ConfigurationProperties("utp.trips")
record TripRules(@DefaultValue("5") double speedKmh, @DefaultValue("2m") Duration start, @DefaultValue("5m") Duration stop) {
}
