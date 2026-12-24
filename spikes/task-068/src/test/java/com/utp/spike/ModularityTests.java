package com.utp.spike;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

class ModularityTests {

    @Test
    void moduleBoundariesAreRespected() {
        var modules = ApplicationModules.of(SpikeApplication.class);

        assertThat(modules.getModuleByName("geofencing")).isPresent();
        modules.verify();
    }
}
