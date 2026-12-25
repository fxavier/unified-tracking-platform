package com.utp;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.ConnectException;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;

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

    /** What the mail server or Keycloak answered may name the person. UTP still says what kind of failure it was. */
    @Test
    void failuresOfOtherSystemsAreNotQuoted() {
        theLogSays("Another system failed: BadRequest 400", HttpClientErrorException.create("400 Bad Request: \"ana@example.com\"",
                HttpStatus.BAD_REQUEST, "Bad Request", HttpHeaders.EMPTY, new byte[0], null));
        theLogSays("Another system failed: ResourceAccessException, caused by ConnectException",
                new ResourceAccessException("GET /users?email=ana@example.com", new ConnectException("ana@example.com")));
    }

    private void theLogSays(String expected, RuntimeException failure) {
        var admin = newOrganization();
        identities.afterRename = () -> {
            throw failure;
        };
        var log = new ListAppender<ILoggingEvent>();
        log.start();
        var root = (Logger) LoggerFactory.getLogger(Logger.ROOT_LOGGER_NAME);
        root.addAppender(log);
        try {
            String path = read(patch(admin, "/organization", Map.of("name", "Other " + UUID.randomUUID())).expectStatus().isEqualTo(500), "$.path");
            assertThat(path).isEqualTo("/api/v1/organization");
        } finally {
            root.detachAppender(log);
        }
        assertThat(log.list).filteredOn(line -> line.getThrowableProxy() != null)
                .extracting(line -> line.getThrowableProxy().getMessage()).contains(expected);
        assertThat(LogWatch.takeFound()).isEmpty();
    }

    @Test
    void requestsThatMakeNoSenseAreNotQuoted() {
        var admin = newOrganization();
        post(admin, "/members", Map.of("email", List.of("ana@example.com"))).expectStatus().isBadRequest();
        report(imei(), clock.instant(), -25.9, 32.6, Map.of("speed", "at -25.9")).expectStatus().isBadRequest();
        assertThat(LogWatch.takeFound()).isEmpty();
    }

    @Test
    void numbersAndIdentifiersMayBeLogged() {
        LoggerFactory.getLogger("test").info("Organization {} has {}", PLATFORM_ADMINISTRATOR, 4711);
        LoggerFactory.getLogger("test").info("at x.Y.z(Y.java:1) ~[spring-security-oauth2-resource-server-7.1.0.jar:7.1.0]");
        assertThat(LogWatch.takeFound()).isEmpty();
    }
}
