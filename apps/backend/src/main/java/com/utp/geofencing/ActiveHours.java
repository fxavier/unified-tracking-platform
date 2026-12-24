package com.utp.geofencing;

import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.Set;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

/**
 * When crossings of a geofence raise alerts. The hours include {@code from} and exclude {@code to}. When {@code to} is
 * not later than {@code from}, they run past midnight and belong to the day on which they start.
 */
public record ActiveHours(@NotEmpty Set<@NotNull DayOfWeek> days, @NotNull LocalTime from, @NotNull LocalTime to) {

    public boolean contain(LocalDateTime moment) {
        var time = moment.toLocalTime();
        var day = moment.getDayOfWeek();
        if (from.isBefore(to)) {
            return days.contains(day) && !time.isBefore(from) && time.isBefore(to);
        }
        return (days.contains(day) && !time.isBefore(from)) || (days.contains(day.minus(1)) && time.isBefore(to));
    }
}
