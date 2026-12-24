package com.utp.fleet.internal;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/** What a member enters about a vehicle or asset. An asset has no {@code vehicle}. Without
 * {@code offlineAfterMinutes} the default silences apply. */
record EntityDetails(@NotBlank @Size(max = 120) String name, @Positive Float speedLimitKmh,
        @Min(5) @Max(43_200) Integer offlineAfterMinutes, @Valid Vehicle vehicle) {

    record Vehicle(@NotBlank @Size(max = 20) String plate, @Size(max = 60) String make, @Size(max = 60) String model) {
    }
}
