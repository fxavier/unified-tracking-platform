package com.utp;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

class ModularityTests {

    @Test
    void moduleBoundariesAreRespected() {
        var modules = ApplicationModules.of(UtpApplication.class);

        assertThat(modules.stream().map(module -> module.getIdentifier().toString()))
                .containsExactlyInAnyOrder("organization", "fleet", "tracking", "geofencing", "alerts", "reporting",
                        "audit", "integrations");
        modules.verify();
    }
}
