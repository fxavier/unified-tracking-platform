package com.utp;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;

/** Every test fails if the backend logged something private during it; see HttpTest. This proves that it would be noticed. */
class LogTests extends HttpTest {

    @ParameterizedTest
    @ValueSource(strings = {"at -25.91, 32.6", "{\"latitude\":1}", "POINT(32.6 1)", "sent to ana@example.com", "Bearer abc",
            "eyJzdWIiOiIxMjM0NTY3ODkwIn0", "/exports/3wKq0m1c9Zr8vYt5uXs2bN7aLdFhJgPeQiRoTyUwKx4", TRACCAR_SECRET})
    void whatIsPrivateIsNoticed(String text) {
        LoggerFactory.getLogger("test").info("Something {}", text);
        assertThat(LogWatch.takeFound()).hasSize(1);
        LoggerFactory.getLogger("test").atInfo().addKeyValue("what", text).log("Something");
        assertThat(LogWatch.takeFound()).hasSize(1);
        LoggerFactory.getLogger("test").error("Failed", new IllegalStateException(new RuntimeException(text)));
        assertThat(LogWatch.takeFound()).hasSize(1);
    }

    @Test
    void numbersAndIdentifiersMayBeLogged() {
        LoggerFactory.getLogger("test").info("Organization {} has {}", PLATFORM_ADMINISTRATOR, 4711);
        assertThat(LogWatch.takeFound()).isEmpty();
    }
}
