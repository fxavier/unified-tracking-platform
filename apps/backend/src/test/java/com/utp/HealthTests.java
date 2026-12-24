package com.utp;

import org.junit.jupiter.api.Test;

class HealthTests extends HttpTest {

    @Test
    void reportsTheBackendAndItsDatabase() {
        http.get().uri("/actuator/health").exchange()
                .expectStatus().isOk()
                .expectBody()
                .jsonPath("$.status").isEqualTo("UP")
                .jsonPath("$.components.db.status").isEqualTo("UP");
    }
}
